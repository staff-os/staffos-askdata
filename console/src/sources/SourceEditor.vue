<script setup lang="ts">
import { askDiscard, afterLeave } from "../leave";
import {
  ref,
  reactive,
  computed,
  watch,
  onMounted,
  onBeforeUnmount,
} from "vue";
import {
  ArrowLeft,
  ArrowRight,
  Check,
  ChevronRight,
  FileDown,
  ShieldCheck,
  PlugZap,
  Eye,
  LockKeyhole,
  Database,
  EyeOff,
} from "lucide-vue-next";
import { allowed, api, run, busy, error, type Catalog } from "../api";
import {
  mapped,
  actionHint,
  diff,
  engines,
  period,
  totals,
  engine,
  blankEndpoint,
  validEndpoint,
  sameEndpoint,
  type Endpoint,
  type Column,
  type Directory,
  type Runs,
  type Source,
  type Version,
  type Engine,
  type Counts,
} from "./model";
import SourceProfile from "./SourceProfile.vue";
import LocalFile from "./LocalFile.vue";
import SourceIcon from "./SourceIcon.vue";
import ObjectPicker from "./ObjectPicker.vue";
import FieldMapping from "./FieldMapping.vue";
import { issue, type MappingDraft } from "./mapping";
import { usageNotice } from "./impact";
import { canModel, type Launch } from "../datasets";
const props = defineProps<{
  initial: Source | null;
  review?: Version;
  dir: Directory;
  runs?: Runs;
  cat: Catalog;
  saved: (published: boolean) => Promise<void>;
}>();
const emit = defineEmits<{ dataset: [v: Launch]; close: [] }>();
const can = (code: string) => allowed(props.cat, "source:" + code);
const labels = ["选择来源", "连接配置", "字段映射", "独立对账", "确认发布"];
const stage = ref(props.review ? 4 : props.initial ? 1 : 0);
const form = reactive<Source>(
  props.initial
    ? { ...props.initial }
    : {
        name: "",
        id: "",
        ref: "",
        object: "",
        intervalMinutes: 0,
        paused: false,
        revision: 0,
      },
);
const kind = ref(props.initial ? engine(props.initial, props.dir) : "");
const csv = ref(""),
  fileName = ref(""),
  excel = ref(false),
  test = ref(""),
  failed = ref(false);
const fields = ref<Column[]>([]),
  mapping = ref<Record<string, string>>({}),
  candidate = ref<Version | undefined>(props.review);
const registered = computed(() =>
  props.dir.connections.filter((x) => !x.endpoint && x.engine === kind.value),
);
const connection = computed(() =>
  registered.value.find((x) => x.ref === form.ref),
);
const original = props.dir.connections.find(
  (c) => c.ref === form.ref,
)?.endpoint;
const lastEndpoint = ref<Endpoint | undefined>(original);
const direct = ref(!!original);
const server = ref<Endpoint>(
  original ? { ...original } : blankEndpoint(kind.value),
);
const password = ref(""),
  reveal = ref(false),
  objects = ref<string[]>([]);
const endpoint = computed(() => ({
  ...server.value,
  schema: kind.value === "mysql" ? server.value.database : server.value.schema,
}));
const reuse = computed(() => sameEndpoint(endpoint.value, lastEndpoint.value));
const testable = computed(
  () => validEndpoint(endpoint.value) && (reuse.value || !!password.value),
);
const draft = () => ({ endpoint: endpoint.value, password: password.value });
function soleChoice() {
  const choices = connection.value?.objects;
  return choices?.length === 1 ? choices[0] : "";
}
function inspectObject(object: string) {
  return api<Column[]>(
    "sources/metadata",
    direct.value
      ? { object, direct: draft(), source: form.id || null }
      : { object, ref: form.ref },
  );
}
async function setMode(manual: boolean) {
  if (direct.value === manual) return;
  if (
    password.value &&
    !(await askDiscard(
      "连接修改",
      "切换配置方式将清除刚填写的数据库密码。",
      "清除密码并切换",
    ))
  )
    return;
  direct.value = manual;
  password.value = "";
  reveal.value = false;
  test.value = "";
  objects.value = [];
  form.ref = manual
    ? ""
    : registered.value.find((c) => c.objects.length)?.ref || "";
  form.object = manual ? "" : soleChoice();
}
watch(
  [server, password],
  () => {
    objects.value = [];
    if (direct.value) form.object = "";
    test.value = "";
    failed.value = false;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
const input = () => ({
  ref: form.ref,
  object: form.object,
  file: kind.value === "csv" ? csv.value : null,
});
const configured = computed(() =>
  kind.value === "csv"
    ? !!csv.value
    : direct.value
      ? testable.value && objects.value.includes(form.object)
      : !!connection.value?.objects.includes(form.object),
);
const bound = computed(() =>
  props.dir.bindings.find((b) => b.source === form.id),
);
const changes = computed(() => diff(bound.value?.columns, fields.value));
const quality = ref(false);
const preview = ref<{ count: number; sample: string[][]; columns: string[] }>();
const savedMapping = ref<MappingDraft>();
function onMappingSaved() {
  if (
    !batch.value &&
    !end.value &&
    periods.every((k) => Object.values(values[k]).every((v) => v === ""))
  )
    checkpoint();
}
const missing = computed(() =>
  props.dir.fields.filter((k) => issue(k, mapping.value)),
);
const batch = ref(""),
  end = ref(props.review?.control.end ?? "");
const periods = ["previous", "current"] as const;
type Inputs = Record<keyof Counts, number | "">;
const empty = (): Inputs => ({ count: "", paid: "", refund: "" });
const values = reactive({ previous: empty(), current: empty() });
const cols = [
  ["count", "笔数"],
  ["paid", "实收（分）"],
  ["refund", "退款（分）"],
] as const;
function valid(x: number | ""): x is number {
  return typeof x === "number" && Number.isSafeInteger(x) && x >= 0;
}
function net(x: Inputs) {
  if (!valid(x.paid) || !valid(x.refund)) return "—";
  return (
    totals(x as Counts).toLocaleString("zh-CN", {
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    }) + " 元"
  );
}
function windowText(i: number) {
  return end.value
    ? period(end.value, i ? -7 : -14) + " 至 " + period(end.value, i ? -1 : -8)
    : "尚未选择周期";
}
const today = new Date(Date.now() + 8 * 3600000).toISOString().slice(0, 10);
const weekError = computed(() =>
  end.value &&
  (end.value > today || new Date(end.value + "T00:00:00Z").getUTCDay() !== 1)
    ? "请选择今天或更早的周一"
    : "",
);
function jump(n: number) {
  stage.value = n;
  error.value = "";
  window.scrollTo(0, 0);
}
// 只比较表单内容，不把数据库密码、文件内容复制到快照中。
const fileRevision = ref(0);
watch(csv, () => fileRevision.value++, { flush: "sync" });
const fingerprint = computed(() =>
  JSON.stringify([
    form,
    server.value,
    direct.value,
    mapping.value,
    batch.value,
    end.value,
    values,
    fileRevision.value,
  ]),
);
const clean = ref(fingerprint.value);
const dirty = computed(
  () => !!password.value || fingerprint.value !== clean.value,
);
function checkpoint() {
  clean.value = fingerprint.value;
}

async function choose(k: Engine, workbook = false) {
  if (kind.value !== k || excel.value !== workbook) {
    if (
      kind.value &&
      dirty.value &&
      !(await askDiscard(
        "连接修改",
        "更换类型会重置本次填写的连接参数。连接名称将保留。",
        "放弃参数并更换",
      ))
    )
      return;
    excel.value = workbook;
    kind.value = k;
    direct.value = k !== "csv";
    server.value = blankEndpoint(k);
    password.value = "";
    reveal.value = false;
    form.ref = k === "csv" ? "csv" : "";
    form.object = "";
    form.intervalMinutes = 0;
    csv.value = "";
    fileName.value = "";
    test.value = "";
    if (!form.name && !form.id) checkpoint();
  }
  jump(1);
}
watch(
  [() => form.ref, () => form.object, csv],
  () => {
    if (!direct.value) test.value = "";
    failed.value = false;
    fields.value = [];
    preview.value = undefined;
    candidate.value = undefined;
  },
  { flush: "sync" },
);
watch(
  [form, csv, mapping, batch, end, values],
  () => {
    candidate.value = undefined;
  },
  { deep: true, flush: "sync" },
);
function canLeave() {
  return (
    !dirty.value ||
    askDiscard(
      "连接修改",
      "离开后，本次填写的内容将丢失。已保存的连接保持不变。",
    )
  );
}
defineExpose({ canLeave });
function unload(e: BeforeUnloadEvent) {
  if (dirty.value) {
    e.preventDefault();
    e.returnValue = true;
  }
}
onMounted(() => window.addEventListener("beforeunload", unload));
onBeforeUnmount(() => window.removeEventListener("beforeunload", unload));
function receive(data: string, filename: string) {
  csv.value = data;
  fileName.value = filename;
  test.value = "";
  if (filename && !form.name.trim() && /\.(csv|tsv|txt)$/i.test(filename))
    form.name = filename.replace(/\.(csv|tsv|txt)$/i, "").slice(0, 64);
}
async function probe() {
  const started = performance.now();
  failed.value = false;
  test.value = "";
  try {
    if (direct.value) {
      objects.value = [];
      if (!testable.value) throw Error("请检查数据库地址、端口、账号及密码");
      const result = await api<{ objects: string[] }>("sources/test", {
        direct: draft(),
        source: form.id || null,
      });
      objects.value = result.objects;
      if (!result.objects.includes(form.object))
        form.object =
          !form.id && result.objects.length === 1 ? result.objects[0] : "";
      test.value =
        "连接成功 · " +
        result.objects.length +
        " 个可见对象 · " +
        Math.round(performance.now() - started) +
        " ms";
      return;
    }
    const v = await api<{
      columns: number;
      rows?: number;
      blanks?: number;
      emptyColumns?: number;
    }>("sources/test", input());
    test.value =
      "可读取 · " +
      v.columns +
      " 个字段" +
      (v.rows == null
        ? ""
        : " · " +
          v.rows +
          " 行 · " +
          (v.blanks ?? 0) +
          " 个空值" +
          (v.emptyColumns ? " · " + v.emptyColumns + " 列全空" : "")) +
      " · " +
      Math.round(performance.now() - started) +
      " ms";
  } catch (e) {
    failed.value = true;
    throw e;
  }
}
const dirStamp = (id: string) => props.dir.usage?.[id]?.stamp ?? "none";
async function save(next: boolean | "dataset") {
  if (!form.name.trim()) throw Error("请填写连接名称");
  if (!configured.value) throw Error("请上传文件或选择已授权的对象");
  if (!test.value) await probe();
  const selected = form.object,
    discovered = objects.value,
    success = test.value;
  const stored = await api<Source>("sources", {
    ...form,
    id: form.id || null,
    impactStamp: form.id ? dirStamp(form.id) : undefined,
    propertyToken: form.id ? props.dir.properties?.[form.id]?.token : undefined,
    action: "save",
    direct: direct.value ? draft() : undefined,
  });
  if (direct.value) {
    lastEndpoint.value = { ...endpoint.value };
    password.value = "";
    reveal.value = false;
    objects.value = discovered;
    form.object = selected;
    test.value = success;
  } else lastEndpoint.value = undefined;
  Object.assign(form, stored);
  checkpoint();
  if (next === "dataset") {
    emit("dataset", {
      id: stored.id,
      file: csv.value || undefined,
      filename: fileName.value || undefined,
    });
    return;
  }
  if (!next) {
    await props.saved(false);
    return;
  }
  fields.value = await api<Column[]>("sources/metadata", input());
  if (savedMapping.value?.revision !== form.revision) {
    savedMapping.value = props.dir.mappingDrafts?.find(
      (d) => d.source === form.id && d.revision === form.revision,
    );
  }
  mapping.value = mapped(props.dir.fields, fields.value, bound.value?.mapping);
  checkpoint();
  jump(2);
}
async function sample() {
  preview.value = await api("sources/preview", input());
}
async function validate() {
  candidate.value = undefined;
  if (weekError.value) throw Error(weekError.value);
  if (!periods.every((k) => Object.values(values[k]).every(valid)))
    throw Error("请填写非负整数，金额需精确到分");
  candidate.value = await api<Version>("datasets/validate", {
    source: form.id,
    file: input().file,
    batch: batch.value,
    mapping: mapping.value,
    control: { end: end.value, ...values },
  });
  checkpoint();
  jump(4);
}
async function publish() {
  if (!candidate.value) return;
  await api("datasets/publish", { id: candidate.value.id, rollback: false });
  checkpoint();
  await props.saved(true);
}
const template = computed(
  () =>
    "data:text/csv;charset=utf-8,%EF%BB%BF" +
    encodeURIComponent(props.dir.fields.join(",") + "\r\n"),
);
</script>
<template>
  <button
    class="dc-link"
    :disabled="busy"
    @click="afterLeave(canLeave(), () => emit('close'))"
  >
    <ArrowLeft :size="16" />返回连接列表
  </button>
  <div class="dc-heading">
    <h1>{{ review ? "复核对账单" : initial ? "编辑与接入" : "新建连接" }}</h1>
    <small v-if="form.id">已保存 · v{{ form.revision }}</small>
  </div>
  <ol class="dc-steps">
    <li
      v-for="(label, i) in labels"
      :key="label"
      :class="{ done: i < stage }"
      :aria-current="stage === i ? 'step' : undefined"
    >
      <i
        ><Check v-if="i < stage" :size="14" /><template v-else>{{
          i + 1
        }}</template></i
      >{{ label }}
    </li>
  </ol>
  <section v-if="stage === 0" class="dc-card dc-block">
    <h2>选择数据来源</h2>
    <p>输入数据库地址直接连接，使用已有引用，或从本地导入文件。</p>
    <div class="dc-options">
      <button
        v-for="(label, k) in engines"
        :key="k"
        :aria-label="label"
        @click="choose(k)"
      >
        <SourceIcon :kind="k" />
        <div>
          <b>{{ label }}</b
          ><small>{{
            k === "csv"
              ? "CSV、TSV、TXT · 最大 2 MB"
              : k === "postgres"
                ? "直接配置 · 默认端口 5432"
                : "直接配置 · 默认端口 3306"
          }}</small>
        </div>
        <ChevronRight :size="17" />
      </button>
      <button aria-label="Excel 工作簿" @click="choose('csv', true)">
        <SourceIcon kind="csv" />
        <div><b>Excel 工作簿</b><small>选择工作表 · 自定标题行</small></div>
        <ChevronRight :size="17" />
      </button>
    </div>
    <details>
      <summary>没有找到需要的数据库？</summary>
      <p>
        选择数据库类型后填写 IP
        或主机名、端口、库名和只读账号。如目标网络未获授权，请联系站点管理员。已有引用无需重新输入密码。
      </p>
    </details>
  </section>
  <fieldset :disabled="busy" v-else class="dc-fields">
    <div v-if="stage === 1" class="dc-layout">
      <section class="dc-card dc-block">
        <div class="dc-tools">
          <h2>
            <SourceIcon :kind="kind" />{{
              kind === "csv"
                ? excel
                  ? "Excel 工作簿"
                  : initial
                    ? "本地文件"
                    : "CSV 文件"
                : engines[kind as Engine] || "未登记的来源"
            }}
          </h2>
          <button class="dc-link" @click="jump(0)">更换类型</button>
        </div>
        <div
          class="dc-modes"
          role="group"
          aria-label="连接方式"
          v-if="kind !== 'csv'"
        >
          <button :aria-pressed="direct" @click="setMode(true)">
            直接配置
          </button>
          <button :aria-pressed="!direct" @click="setMode(false)">
            已有引用
          </button>
        </div>
        <label
          >连接名称<input
            maxlength="64"
            v-model="form.name"
            placeholder="例如，华东零售流水"
          /><small v-if="form.id"
            >只需改名时，请从连接详情选择「编辑属性」，保留当前配置版本和复核排期。</small
          ></label
        >
        <template v-if="kind === 'csv'">
          <LocalFile
            :label="
              initial
                ? '重新上传 CSV 或 Excel'
                : excel
                  ? '上传 Excel'
                  : '上传 CSV'
            "
            :current="fileName"
            :receive="receive"
          />
          <a :href="template" download="销售流水模板.csv" class="dc-link"
            ><FileDown :size="15" />下载字段模板</a
          >
        </template>
        <template v-else>
          <template v-if="direct">
            <div class="grid dc-host">
              <label
                >服务器地址<input
                  aria-label="服务器地址"
                  v-model.trim="server.host"
                  maxlength="253"
                  autocomplete="off"
                  placeholder="IP 地址或主机名"
                  spellcheck="false"
              /></label>
              <label
                >端口<input
                  type="number"
                  v-model.number="server.port"
                  min="1"
                  max="65535"
                  step="1"
              /></label>
            </div>
            <div :class="{ grid: kind === 'postgres' }">
              <label
                >数据库名称<input
                  v-model.trim="server.database"
                  maxlength="63"
                  placeholder="例如 sales"
                  autocomplete="off"
              /></label>
              <label v-if="kind === 'postgres'"
                >模式（Schema）<input
                  v-model.trim="server.schema"
                  maxlength="63"
                  placeholder="public"
              /></label>
            </div>
            <div class="grid">
              <label
                >用户名<input
                  v-model.trim="server.user"
                  autocomplete="off"
                  maxlength="128"
                  placeholder="数据库只读账号"
              /></label>
              <div class="dc-secret">
                <label
                  >密码<input
                    v-model="password"
                    :type="reveal ? 'text' : 'password'"
                    autocomplete="new-password"
                    :placeholder="
                      reuse ? '留空沿用已保存的密码' : '请输入数据库密码'
                    "
                    maxlength="1024"
                /></label>
                <button
                  class="dc-link"
                  :aria-label="reveal ? '隐藏密码' : '显示密码'"
                  @click="reveal = !reveal"
                >
                  <component :is="reveal ? EyeOff : Eye" :size="16" />
                </button>
              </div>
            </div>
            <p
              class="dc-warn"
              v-if="server.host && !/^[a-zA-Z0-9.-]+$/.test(server.host)"
            >
              地址只填 IP 或主机名，端口请单独填写。
            </p>
            <p
              class="dc-warn"
              v-if="
                server.port &&
                (server.port < 1 ||
                  server.port > 65535 ||
                  !Number.isInteger(server.port))
              "
            >
              端口应为 1 至 65535 的整数。
            </p>
            <div class="dc-line dc-test dc-discover">
              <button
                v-if="can('test') && can('inspect')"
                :disabled="!testable"
                @click="run(probe)"
              >
                <PlugZap :size="16" />测试连接
              </button>
              <span v-if="test" class="dc-ok" role="status">{{ test }}</span>
              <small v-else>测试成功后读取可见的表和视图</small>
            </div>
            <p v-if="test && !objects.length" class="dc-warn">
              没有可用对象，请核对数据库、模式和账号的查询权限。
            </p>
            <ObjectPicker
              v-model="form.object"
              label="表或视图"
              :fields="dir.fields"
              :objects="objects"
              :schema="endpoint.schema"
              :inspect="can('inspect') ? inspectObject : undefined"
            />
          </template>
          <div v-else-if="registered.length" class="grid">
            <label
              >数据来源<select
                v-model="form.ref"
                @change="form.object = soleChoice()"
              >
                <option disabled value="">选择只读引用</option>
                <option
                  v-for="v in registered"
                  :key="v.ref"
                  :value="v.ref"
                  :disabled="!v.objects.length"
                >
                  {{ v.ref }}
                </option>
              </select></label
            >
            <ObjectPicker
              :key="form.ref"
              v-model="form.object"
              label="只读对象"
              :fields="dir.fields"
              :objects="connection?.objects || []"
              :schema="connection?.schema || ''"
              :inspect="can('inspect') ? inspectObject : undefined"
            />
          </div>
          <p v-else class="dc-warn">没有可用引用，请切换到直接配置。</p>
          <label
            >定时复核<select v-model="form.intervalMinutes">
              <option :value="0">手动复核</option>
              <option :value="15">每 15 分钟</option>
              <option :value="60">每小时</option>
              <option :value="1440">每天</option>
            </select></label
          >
          <p v-if="!direct && registered.length && !configured" class="dc-warn">
            {{
              connection?.objects.length && !form.object
                ? "请选择要接入的对象。"
                : "原引用或对象不可用。请重新选择已登记的只读对象。"
            }}
          </p>
        </template>
        <div v-if="!direct" class="dc-line dc-test">
          <button
            v-if="can('test')"
            :disabled="!configured"
            @click="run(probe)"
          >
            <PlugZap :size="16" />测试连接</button
          ><span v-if="test" class="dc-ok" role="status">{{ test }}</span>
        </div>
      </section>
      <aside class="dc-card dc-block">
        <h2><ShieldCheck :size="18" />接入说明</h2>
        <p v-if="dir.usage?.[form.id]" class="dc-warn">
          {{ usageNotice(dir, form.id) }}
        </p>
        <template v-if="kind === 'csv'"
          ><b>文件预检</b>
          <p>
            文本支持 UTF-8、GBK 和 UTF-16，可选分隔符和行范围。Excel
            先选工作表。测试检查表头、列数、空值和行数。销售模板需要两周流水，通用数据集可自选字段。
          </p>
          <b>再次接入</b>
          <p>
            仅保存连接配置。离开此页后，再次接入需要重新选择文件。
          </p></template
        >
        <template v-else>
          <template v-if="direct">
            <b>数据库地址</b>
            <p>
              请填写问数服务所在网络能访问的地址，端口默认为
              {{ kind === "postgres" ? "5432" : "3306" }}。{{
                kind === "postgres"
                  ? "模式通常为 public。"
                  : "MySQL 使用数据库名作为模式。"
              }}
            </p>
            <b>只读账号</b>
            <p>
              使用仅有查询权限的账号。密码加密保存，重新编辑时不会显示原密码。变更数据库参数后需重新输入。
            </p>
          </template>
          <b v-else>授权范围</b>
          <p v-if="!direct">
            凭据由服务端保管，仅显示本租户获准读取的对象。测试连接不会修改源库。
          </p>
          <b>复核方式</b>
          <p>
            定时复核按已发布的口径检查原批次。保存配置的变更会取消旧排期，发布后生效。新周期需单独对账。
          </p></template
        >
        <template
          v-if="
            savedMapping ||
            dir.mappingDrafts?.some(
              (item) =>
                item.source === form.id && item.revision === form.revision,
            )
          "
        >
          <b>已有映射草稿</b>
          <p>
            保持连接配置不变，探查后可以继续映射。改名、更换对象或调整复核方式后保存会清除草稿。
          </p>
        </template>
        <b>发布范围</b>
        <p>
          选择「保存并建数据集」可自选字段、关联其他表。使用销售模板时，选择「保存并探查字段」映射
          8 个标准字段。
        </p>
      </aside>
    </div>
    <template v-else-if="stage === 2">
      <section class="dc-card">
        <div class="dc-tools">
          <div>
            <h2>销售流水 · 字段映射</h2>
            <small
              >{{ form.name }} · 已匹配
              {{ dir.fields.length - missing.length }} /
              {{ dir.fields.length }}</small
            >
          </div>
          <div class="dc-actions">
            <button
              @click="mapping = mapped(dir.fields, fields, bound?.mapping)"
            >
              恢复自动匹配</button
            ><button
              v-if="can('preview') && can('inspect') && can('read')"
              :aria-expanded="quality"
              @click="quality = !quality"
            >
              {{ quality ? "收起字段质量" : "字段质量" }}</button
            ><button v-if="can('preview')" @click="run(sample)">
              <Eye :size="16" />脱敏预览
            </button>
          </div>
        </div>
        <div v-if="bound" class="dc-tip">
          {{ changes.length ? changes.join("，") : "与最近发布的结构一致" }}
        </div>
        <SourceProfile
          v-if="quality && can('preview') && can('inspect') && can('read')"
          :source="form"
          :file="csv || undefined"
          :filename="fileName"
        />
        <FieldMapping
          v-model="mapping"
          v-model:draft="savedMapping"
          :keys="dir.fields"
          :fields="fields"
          :source="form"
          :file="csv"
          :can-save="can('manage') && can('inspect')"
          @saved="onMappingSaved"
        />
        <details>
          <summary>全部来源字段（{{ fields.length }}）</summary>
          <div class="dc-scroll">
            <table class="dc-table">
              <thead>
                <tr>
                  <th>字段</th>
                  <th>类型</th>
                  <th>键</th>
                  <th>说明</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="c in fields" :key="c.name">
                  <td>{{ c.name }}</td>
                  <td>{{ c.type }}</td>
                  <td>{{ c.primary ? "主键" : "—" }}</td>
                  <td>{{ c.description || "—" }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </details>
      </section>
      <section v-if="preview" class="dc-card">
        <div class="dc-tools">
          <h2>
            <LockKeyhole :size="16" />{{ preview.count }} 行 · 脱敏预览前
            {{ preview.sample.length }} 行
          </h2>
          <button class="dc-link" @click="preview = undefined">收起预览</button>
        </div>
        <div class="dc-scroll">
          <table class="dc-table">
            <thead>
              <tr>
                <th v-for="n in preview.columns" :key="n">{{ n }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(r, i) in preview.sample" :key="i">
                <td v-for="(v, j) in r" :key="j">{{ v }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
    <form v-else-if="stage === 3" id="control" @submit.prevent="run(validate)">
      <section class="dc-card dc-block">
        <h2>独立对账单</h2>
        <p>
          请根据源端独立统计填写。金额以分录入，退款填正数。两期均为完整自然周。
        </p>
        <div class="grid">
          <label
            >批次编号<input
              v-model.trim="batch"
              required
              pattern="[A-Za-z0-9_.\-]{1,72}"
              maxlength="72"
              placeholder="使用英文、数字、点、短横线或下划线"
          /></label>
          <label
            >截止周一（不含）<input
              type="date"
              v-model="end"
              :max="today"
              required
          /></label>
        </div>
        <p v-if="weekError" class="dc-warn">{{ weekError }}</p>
        <div v-for="(key, i) in periods" :key="key" class="dc-period">
          <div class="dc-tools">
            <b>{{ i ? "本期" : "前期" }}　{{ windowText(i) }}</b
            ><span>净额　{{ net(values[key]) }}</span>
          </div>
          <div class="grid three">
            <label v-for="[k, title] in cols" :key="k"
              >{{ title
              }}<input
                type="number"
                required
                min="0"
                step="1"
                :max="k === 'count' ? 10000 : Number.MAX_SAFE_INTEGER"
                v-model.number="values[key][k]"
                placeholder="请输入整数"
            /></label>
          </div>
        </div>
      </section>
    </form>
    <section v-else-if="candidate" class="dc-card dc-block">
      <h2 class="dc-ok"><Check :size="19" />两期对账通过</h2>
      <p>{{ form.name }} · {{ candidate.batch }}</p>
      <div class="dc-scroll">
        <table class="dc-table">
          <thead>
            <tr>
              <th>统计周期</th>
              <th>笔数</th>
              <th>实收（分）</th>
              <th>退款（分）</th>
              <th>净额</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(k, i) in periods" :key="k">
              <td>{{ windowText(i) }}</td>
              <td>{{ candidate.control[k].count }}</td>
              <td>{{ candidate.control[k].paid }}</td>
              <td>{{ candidate.control[k].refund }}</td>
              <td>{{ net(candidate.control[k]) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="dc-digest">SHA-256　{{ candidate.digest }}</p>
      <div class="dc-tip">
        <Database :size="16" />发布后，新的问数将使用此批次。{{
          runs?.active
            ? "当前使用 " +
              (dir.sources.find((x) => x.id === runs?.active?.source)?.name ||
                "已发布连接") +
              " / " +
              runs.active.batch +
              "。"
            : ""
        }}历史看板继续使用原快照。
      </div>
    </section>
    <p v-if="error" class="dc-warn">
      {{ failed ? "连接测试失败。" : "" }}{{ actionHint(error) }}
    </p>
    <div class="dc-foot">
      <button v-if="review" @click="emit('close')">关闭对账单</button
      ><button v-else @click="jump(stage - 1)">
        <ArrowLeft :size="15" />上一步
      </button>
      <div class="dc-actions" v-if="stage === 1">
        <button
          v-if="can('test')"
          :disabled="!configured || !form.name.trim()"
          @click="run(() => save(false), '连接已保存')"
        >
          保存连接
        </button>
        <button
          v-if="canModel(cat) && can('test')"
          :disabled="!configured || !form.name.trim()"
          @click="run(() => save('dataset'))"
        >
          保存并建数据集
        </button>
        <button
          v-if="can('test') && can('inspect')"
          class="primary"
          :disabled="!configured || !form.name.trim()"
          @click="run(() => save(true))"
        >
          保存并探查字段 <ArrowRight :size="15" />
        </button>
      </div>
      <button
        v-if="stage === 2 && can('validate')"
        class="primary"
        :disabled="!!missing.length"
        @click="jump(3)"
      >
        下一步，独立对账 <ArrowRight :size="15" />
      </button>
      <button
        v-if="stage === 3"
        type="submit"
        form="control"
        :disabled="!!weekError"
        class="primary"
      >
        校验并对账
      </button>
      <button
        v-if="stage === 4 && !review && can('history')"
        @click="emit('close')"
      >
        稍后发布
      </button>
      <button
        v-if="stage === 4 && can('publish')"
        class="primary"
        @click="run(publish, '数据集已发布')"
      >
        发布数据集
      </button>
    </div>
  </fieldset>
</template>
