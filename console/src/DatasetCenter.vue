<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { askDiscard } from "./leave";
import { computed, nextTick, onMounted, ref, watch } from "vue";
import {
  ArrowLeft,
  Plus,
  Layers3,
  ArrowRight,
  Database,
  Check,
  Search,
  RefreshCw,
  TriangleAlert,
} from "lucide-vue-next";
import { api, allowed, busy, error, run, loadPage, type Catalog } from "./api";
import { time, type Directory } from "./sources/model";
import {
  availableFields,
  operations,
  type Head,
  type Field,
  type Spec,
  type Summary,
  type Launch,
} from "./datasets";
import CalculatedFields from "./CalculatedFields.vue";
import { validateFields, projected, type Calculation } from "./calculations";
import DatasetRestore from "./DatasetRestore.vue";
import type { VersionPage } from "./datasetRestore";
import DatasetAppend from "./DatasetAppend.vue";
import {
  appendPayload,
  inputs,
  type Rule,
  type Receipt,
  type Entry,
  type Action,
  type Uploads,
} from "./append";
import QualityEditor from "./QualityEditor.vue";
import QualityReport from "./QualityReport.vue";
import {
  qualityDraft,
  ruleCount,
  qualityError,
  type QualityReport as QualityResult,
} from "./quality";
import DatasetDelta from "./DatasetDelta.vue";
import type { Delta, Focus, Line } from "./delta";
import RelationEditor from "./RelationEditor.vue";
import {
  blankNode,
  openGraph,
  status,
  graphLinks,
  linksFor,
} from "./relations";
import "./dataset.css";
import { impactFor } from "./sources/impact";
import TransferReview, { type Transfer } from "./TransferReview.vue";
import {
  revisionPlan,
  applyPlan,
  transferKey,
  type Revision,
} from "./revisions";
import RevisionCheck from "./RevisionCheck.vue";
import ReaderPicker, { type Member } from "./ReaderPicker.vue";
import RepairFields from "./RepairFields.vue";
import { planRepairs, type Repair, type Missing } from "./repairs";
const confirmAction = useConfirmation();
const repairs = ref<Repair[]>([]);
const mappingConfirmed = ref(false);
const pending = computed(() =>
  repairs.value.some((r) => !r.chosen && !r.removed),
);
type TypeChange = {
  source: string;
  column: string;
  before: string;
  after: string;
};
type Preview = {
  batch?: Summary;
  receipt?: Receipt;
  delta?: Delta | null;
  summary: Summary;
  digest: string;
  typeChanges: TypeChange[];
  missingBaseline: boolean;
  missingFields: Missing[];
  sourceChanges: Revision[];
  transfer?: Transfer;
  members: Member[];
  quality?: QualityResult | null;
  qualityChanged: boolean;
};
const typeConfirmed = ref(false);
const qualityConfirmed = ref(false);
const quality = ref(qualityDraft());
const props = defineProps<{
  cat: Catalog;
  refresh: () => Promise<void>;
  launch?: Launch;
}>();
const emit = defineEmits<{
  ask: [id: string];
  terms: [id: string];
  metrics: [id: string];
  grant: [id: string];
  sources: [];
}>();
const dir = ref<Directory>(),
  stage = ref(0),
  q = ref(""),
  name = ref(""),
  readers = ref<string[]>([]),
  editing = ref<Head>();
const nodes = ref([blankNode()]),
  graph = ref<InstanceType<typeof RelationEditor>>(),
  originFilter = ref("");
const fields = ref<Field[]>([]),
  preview = ref<Preview>(),
  count = ref(""),
  total = ref(""),
  term = ref(""),
  only = ref(false);
const appending = ref(false);
const action = ref<Action>();
const batchConfirmed = ref(false);
const verb = computed(() =>
  action.value?.kind === "remove" ? "移除" : "恢复",
);
const correction = ref<Entry>();
const correctionConfirmed = ref(false);
const removed = computed(() => preview.value?.receipt?.correction);
const rule = ref<Rule>({ keys: [], mode: "partition" });
const uploads = ref<Uploads>({});
const control = computed(() => preview.value?.batch ?? preview.value?.summary);
const fileMain = computed(
  () =>
    dir.value?.sources.find((s) => s.id === editing.value?.spec.main.source)
      ?.ref === "csv",
);
const appendReady = computed(
  () =>
    editing.value &&
    inputs(editing.value.spec, available.value).every(
      (p) => p.available && (!p.file || uploads.value[p.id]),
    ),
);
const sourceConfirmed = ref(false);
const transferConfirmed = ref(false);
const readersConfirmed = ref(false);
const migration = computed(() => transferKey(editing.value?.spec, nodes.value));
watch(migration, (key) => {
  if (key) readers.value = [];
});
const changes = computed(() =>
  revisionPlan(editing.value, nodes.value, fields.value, dir.value),
);
const selected = computed(() => fields.value.filter((f) => f.role));
const calculations = ref<Calculation[]>([]),
  editingFormula = ref(false),
  failure = ref(""),
  trial = ref<Summary>(),
  calculatedTotal = ref("");
const published = computed(() => projected(selected.value, calculations.value));
const firstDerived = computed(
  () => selected.value.filter((f) => f.role === "number").length,
);
const secondControl = computed(
  () =>
    firstDerived.value > 0 &&
    !!control.value?.totals[firstDerived.value]?.count,
);
const measures = computed(() =>
  published.value.filter((f) => f.role === "number"),
);
const invalid = computed(() =>
  pending.value
    ? "请为每个缺失字段选择新列或移除"
    : validateFields(selected.value, calculations.value),
);
watch(
  [fields, calculations, quality],
  () => {
    trial.value = undefined;
    failure.value = "";
    if (stage.value === 2) error.value = "";
  },
  { deep: true },
);
const canPublish = computed(() => allowed(props.cat, "source:publish"));
const governed = (id: string) =>
  props.cat.datasets?.find((d) => d.id === id)?.managed;
const restricted = computed(() => editing.value && governed(editing.value.id));
const available = computed(
  () => dir.value?.sources.filter((s) => !s.paused) || [],
);
const heads = computed(() => dir.value?.datasets || []);
const listed = computed(() =>
  heads.value.filter((h) =>
    h.spec.name.toLowerCase().includes(q.value.trim().toLowerCase()),
  ),
);
const shown = computed(() =>
  fields.value.filter(
    (f) =>
      (!originFilter.value || originFilter.value === f.source) &&
      (!only.value || f.role) &&
      [f.column, f.label, meta(f)?.description]
        .join(" ")
        .toLowerCase()
        .includes(term.value.trim().toLowerCase()),
  ),
);
const ready = computed(
  () =>
    (!readers.value.length || !!dir.value?.readerSelection) &&
    name.value.trim() &&
    nodes.value.every((_, i) => !status(nodes.value, i)),
);
function forget(ids: string[]) {
  fields.value = fields.value.filter((f) => !ids.includes(f.source || ""));
}
function meta(f: Field) {
  return nodes.value
    .find((n) => n.side.ref.source === f.source)
    ?.side.columns.find((c) => c.name === f.column);
}
function tableTitle(f: Field) {
  const i = nodes.value.findIndex((n) => n.side.ref.source === f.source);
  return i === 0 ? "主表" : i === 1 ? "关联表" : "关联表" + i;
}
function sourceName(id: string) {
  return dir.value?.sources.find((c) => c.id === id)?.name || "原连接已删除";
}
function start(n: number) {
  stage.value = n;
  error.value = "";
  window.scrollTo(0, 0);
}
async function reload() {
  dir.value = await api<Directory>("sources");
}
async function open(h?: Head, launch?: Launch, append = false, target?: Entry) {
  action.value = undefined;
  batchConfirmed.value = false;
  correction.value = target;
  correctionConfirmed.value = false;
  appending.value = append;
  uploads.value = {};
  rule.value = target?.receipt?.rule ?? { keys: [], mode: "partition" };
  repairs.value = [];
  editing.value = h;
  const old = h?.spec;
  quality.value = qualityDraft(old?.quality);
  const opened = openGraph(available.value, old, launch?.id);
  nodes.value = opened.nodes;
  fields.value = opened.fields;
  calculations.value = (old?.calculations ?? []).map((c) => ({ ...c }));
  editingFormula.value = false;
  trial.value = undefined;
  failure.value = "";
  const main = nodes.value[0].side;
  if (launch?.file && main.ref.source === launch.id) {
    main.file = launch.file;
    main.filename = launch.filename;
  }
  name.value =
    old?.name || available.value.find((s) => s.id === launch?.id)?.name || "";
  readers.value = restricted.value ? [] : [...(old?.readers || [])];
  preview.value = undefined;
  term.value = "";
  only.value = false;
  originFilter.value = "";
  start(1);
  await nextTick();
  await graph.value?.inspect();
}
onMounted(() => {
  loadPage(async () => {
    await reload();
    const target = props.launch;
    if (!target) return;
    if (!target.update) return open(undefined, target);
    const h = dir.value?.datasets?.find(
      (d) =>
        d.id === target.update?.id &&
        d.version === target.update?.version &&
        d.active,
    );
    const s = available.value.find(
      (s) => s.id === target.id && s.revision === target.revision,
    );
    const impact = h && s && dir.value && impactFor(h, s, dir.value);
    if (!impact || impact.paused)
      throw Error("连接或数据集已变化，请返回连接详情重新核对。");
    await open(h);
  });
});
function canLeave() {
  return (
    !stage.value ||
    askDiscard(
      "数据集配置",
      "离开后，本次未发布的字段和关联设置将丢失。已发布的数据集不受影响。",
    )
  );
}
defineExpose({ canLeave });
async function close() {
  if (!(await canLeave())) return;
  uploads.value = {};
  nodes.value = [blankNode()];
  start(0);
}
function configure() {
  editingFormula.value = false;
  trial.value = undefined;
  failure.value = "";
  fields.value = availableFields(
    nodes.value[0].side,
    nodes.value.slice(1).map((n) => n.side),
    fields.value,
  );
  repairs.value = planRepairs(
    editing.value,
    nodes.value,
    fields.value,
    dir.value,
  );
  originFilter.value = "";
  term.value = "";
  only.value = false;
  start(2);
}
const spec = computed<Spec>(() => ({
  id: editing.value?.id || null,
  version: editing.value?.version || 0,
  name: name.value.trim(),
  readers: readers.value,
  main: nodes.value[0].side.ref,
  lookup: null,
  strict: true,
  links: graphLinks(nodes.value),
  fields: selected.value,
  calculations: calculations.value,
  quality: ruleCount(quality.value) ? quality.value : undefined,
}));
async function inspectBatch(next: Action) {
  const h = editing.value!;
  await open(h, undefined, true);
  action.value = next;
  try {
    await verify();
  } catch (e) {
    action.value = undefined;
    appending.value = false;
    throw e;
  }
}
function payload() {
  if (action.value && editing.value) {
    const h = editing.value;
    return {
      spec: { ...h.spec, id: h.id, version: h.version },
      batchAction: action.value,
    };
  }
  if (appending.value && editing.value)
    return appendPayload(
      editing.value,
      rule.value,
      uploads.value,
      correction.value,
    );
  return {
    spec: spec.value,
    files: Object.fromEntries(
      nodes.value
        .filter((n) => n.side.file)
        .map((n) => [n.side.ref.source, n.side.file]),
    ),
  };
}
async function verify(testOnly = false) {
  if (!appending.value && pending.value) throw Error("请先处理缺失字段");
  correctionConfirmed.value = false;
  transferConfirmed.value = false;
  readersConfirmed.value = false;
  sourceConfirmed.value = false;
  mappingConfirmed.value = false;
  typeConfirmed.value = false;
  qualityConfirmed.value = false;
  failure.value = "";
  trial.value = undefined;
  preview.value = undefined;
  try {
    preview.value = await api<Preview>("datasets/validate", {
      dataset: payload(),
    });
  } catch (e) {
    if (e instanceof Error && e.message.includes("计算字段「")) {
      editingFormula.value = true;
      failure.value = e.message;
      return;
    }
    throw e;
  }
  trial.value = preview.value.summary;
  if (testOnly) return;
  calculatedTotal.value = "";
  count.value = "";
  total.value = "";
  start(3);
}
async function compare(choice: Focus) {
  try {
    return await api<Line[]>("datasets/validate?compare=true", {
      ...choice,
      dataset: { ...payload(), digest: preview.value?.digest },
    });
  } catch (e) {
    if ((e as { status?: number }).status === 409) {
      preview.value = undefined;
      trial.value = undefined;
      if (action.value) {
        action.value = undefined;
        start(0);
      } else start(2);
    }
    throw e;
  }
}
async function save() {
  await api("datasets/publish", {
    rollback: false,
    operation: "publish",
    dataset: {
      ...payload(),
      digest: preview.value?.digest,
      batchReview: batchConfirmed.value ? preview.value?.digest : undefined,
      correctionReview: correctionConfirmed.value
        ? preview.value?.digest
        : undefined,
      transferReview: transferConfirmed.value
        ? preview.value?.digest
        : undefined,
      readerReview: readersConfirmed.value ? preview.value?.digest : undefined,
      sourceReview: sourceConfirmed.value ? preview.value?.digest : undefined,
      mappingReview: mappingConfirmed.value ? preview.value?.digest : undefined,
      qualityReview: qualityConfirmed.value ? preview.value?.digest : undefined,
      typeReview: typeConfirmed.value ? preview.value?.digest : undefined,
      rows: Number(count.value),
      total: total.value.trim(),
      calculatedTotal: calculatedTotal.value.trim(),
    },
  });
  start(0);
  q.value = "";
  uploads.value = {};
  nodes.value = [blankNode()];
  await props.refresh();
  await reload();
}
const history = ref<{ head: Head; first: VersionPage }>();
async function versions(h: Head) {
  history.value = {
    head: h,
    first: await api<VersionPage>("datasets/validate?versions=list", {
      id: h.id,
      version: h.version,
    }),
  };
  start(0);
}
function leaveHistory() {
  history.value = undefined;
  start(0);
}
async function restored() {
  leaveHistory();
  await props.refresh();
  await reload();
}
async function withdraw(h: Head) {
  if (
    !(await confirmAction(
      "撤回数据集",
      "撤回「" + h.spec.name + "」后，已授权账号也将无法继续查询。",
      "撤回数据集",
      "danger",
    ))
  )
    return;
  run(async () => {
    await api("datasets/publish", {
      rollback: false,
      operation: "withdraw",
      dataset: { spec: { ...h.spec, id: h.id, version: h.version } },
    });
    await props.refresh();
    await reload();
  }, "数据集已撤回");
}
</script>
<template>
  <div class="ds">
    <DatasetRestore
      v-if="history"
      :head="history.head"
      :first="history.first"
      :publish="canPublish"
      :finish="restored"
      @close="leaveHistory"
    />
    <template v-else-if="stage === 0">
      <div class="title">
        <div>
          <h1>数据集</h1>
          <p>从已保存的连接选列、关联和汇总，发布后即可问数。</p>
        </div>
        <div class="row">
          <button :disabled="busy" @click="run(reload)" aria-label="刷新数据集">
            <RefreshCw :size="16" />
          </button>
          <button
            class="primary"
            :disabled="busy || !available.length"
            @click="run(() => open())"
          >
            <Plus :size="16" />新建数据集
          </button>
        </div>
      </div>
      <section v-if="dir">
        <div class="dsbar">
          <h2>
            我维护的数据集 <small>{{ heads.length }}</small>
          </h2>
          <label class="find"
            ><Search :size="16" /><input
              type="search"
              aria-label="搜索数据集"
              placeholder="搜索名称"
              v-model="q"
          /></label>
        </div>
        <div class="nothing" v-if="!listed.length">
          <Layers3 :size="34" />
          <h3>
            {{
              q
                ? "没有匹配的结果"
                : available.length
                  ? "把业务表整理成可问的数据集"
                  : "请先保存一条数据连接"
            }}
          </h3>
          <p v-if="!q">例如，关联库存明细和仓库档案，按仓库汇总可用数量。</p>
          <button v-if="q" @click="q = ''">清空筛选</button
          ><button v-else-if="!available.length" @click="emit('sources')">
            前往数据连接 <ArrowRight :size="15" />
          </button>
        </div>
        <div v-for="h in listed" :key="h.id" class="dataset-item">
          <div>
            <h3>
              <Layers3 :size="17" />{{ h.spec.name }}
              <small>v{{ h.version }}</small>
              <small v-if="ruleCount(h.spec.quality)"
                >质量规则 {{ ruleCount(h.spec.quality) }} 条</small
              >
            </h3>
            <small>{{
              [h.spec.main, ...linksFor(h.spec).map((l) => l.table)]
                .map((r) => sourceName(r.source))
                .join(" · ")
            }}</small>
          </div>
          <div>
            {{ h.summary.rows.toLocaleString() }} 行 ·
            {{ projected(h.spec.fields, h.spec.calculations || []).length }}
            个字段<small>{{ time(h.time) }}</small>
          </div>
          <div>
            <b :class="h.active ? 'live' : ''">{{
              h.active ? "已发布" : "已撤回"
            }}</b
            ><small>{{
              governed(h.id)
                ? "行列权限"
                : h.spec.readers.length
                  ? "另授权 " + h.spec.readers.length + " 人"
                  : "仅自己"
            }}</small>
          </div>
          <div class="row">
            <button
              v-if="h.active && allowed(cat, 'query:run')"
              :disabled="busy"
              class="primary"
              @click="emit('ask', h.id)"
            >
              去问数
            </button>
            <button
              v-if="
                h.active &&
                allowed(cat, 'definition:read') &&
                allowed(cat, 'query:run')
              "
              :disabled="busy"
              @click="emit('terms', h.id)"
            >
              业务词典
            </button>
            <button
              v-if="
                h.active &&
                allowed(cat, 'definition:read') &&
                allowed(cat, 'query:run')
              "
              :disabled="busy"
              @click="emit('metrics', h.id)"
            >
              数据集指标
            </button>
            <button
              v-if="
                h.active &&
                allowed(cat, 'access:read') &&
                cat.datasets?.some((d) => d.owner && d.id === h.id)
              "
              :disabled="busy"
              @click="emit('grant', h.id)"
            >
              行列权限
            </button>
            <button
              v-if="
                h.active &&
                allowed(cat, 'source:preview') &&
                allowed(cat, 'query:run')
              "
              :disabled="busy"
              @click="run(() => versions(h))"
            >
              历史版本
            </button>
            <button :disabled="busy" @click="run(() => open(h))">
              更新版本
            </button>
            <button
              v-if="h.active && canPublish"
              class="link"
              :disabled="busy"
              @click="withdraw(h)"
            >
              撤回
            </button>
          </div>
        </div>
      </section>
    </template>
    <template v-else-if="dir">
      <button class="link" :disabled="busy" @click="close">
        <ArrowLeft :size="16" />返回数据集
      </button>
      <div class="title">
        <h1>
          {{
            action
              ? verb + "批次"
              : correction
                ? "更正批次"
                : appending
                  ? "追加文件"
                  : editing
                    ? "更新数据集"
                    : "新建数据集"
          }}
        </h1>
        <div v-if="!action" class="journey">
          <span
            v-for="(s, i) in correction
              ? ['更正文件', '原批范围', '核对发布']
              : appending
                ? ['上传文件', '防重规则', '核对发布']
                : ['选择来源', '配置字段', '核对发布']"
            :key="s"
            :class="{ now: stage === i + 1 }"
            ><i
              ><Check v-if="i + 1 < stage" :size="14" /><template v-else>{{
                i + 1
              }}</template></i
            >{{ s }}</span
          >
        </div>
      </div>
      <fieldset :disabled="busy">
        <DatasetAppend
          v-if="editing && fileMain && stage < 3"
          :key="correction?.version ?? Number(appending)"
          :target="correction"
          :prior="editing"
          :stage="stage"
          :sources="dir.sources"
          :permitted="
            allowed(cat, 'source:preview') && allowed(cat, 'query:run')
          "
          :active="appending"
          v-model:uploads="uploads"
          v-model:rule="rule"
          @review="(a) => run(() => inspectBatch(a))"
          @switch="(v, t) => run(() => open(editing, undefined, v, t))"
        />
        <template v-if="stage === 1 && !appending">
          <section>
            <div class="dsbar">
              <h2><Database :size="18" />来源与关联</h2>
              <small>主表保留全部行 · 最多 5 张关联表</small>
            </div>
            <div class="ds-two">
              <label
                >数据集名称<input
                  v-model="name"
                  maxlength="60"
                  placeholder="例如，分仓库存"
              /></label>
              <p v-if="restricted">
                已启用行列权限。换版后仅创建者可见，请为新版本重新授权。
              </p>
              <div v-else-if="!dir?.readerSelection">
                <strong>问数范围</strong>
                <p>没有读者目录权限，只能私有发布。</p>
                <button v-if="readers.length" @click="readers = []">
                  移除原有 {{ readers.length }} 位读者
                </button>
              </div>
              <ReaderPicker
                v-else
                v-model="readers"
                :key="migration || 'original'"
              />
            </div>
            <p v-if="migration && !restricted" class="warning">
              更换连接时已清空原读者。默认仅自己可见，需要共享请重新指定并在发布前确认。
            </p>
            <RevisionCheck
              v-if="changes && editing"
              :plan="changes"
              :current="spec"
              :prior="editing.spec"
              :source-name="sourceName"
              @apply="applyPlan(changes, fields)"
            />
            <RelationEditor
              ref="graph"
              v-model="nodes"
              :sources="available"
              @forget="forget"
            /></section
        ></template>
        <template v-if="stage === 2 && !appending">
          <RepairFields
            v-if="repairs.length"
            :items="repairs"
            :fields="fields"
            :calculations="calculations"
            :source-name="sourceName"
          />
          <div class="field-mode" role="group" aria-label="配置方式">
            <button
              aria-label="来源字段"
              :aria-pressed="!editingFormula"
              @click="editingFormula = false"
            >
              来源字段 <small>{{ selected.length }}</small>
            </button>
            <button
              aria-label="计算字段"
              :aria-pressed="editingFormula"
              @click="editingFormula = true"
            >
              计算字段 <small>{{ calculations.length }}</small>
            </button>
          </div>
          <CalculatedFields
            v-if="editingFormula"
            v-model="calculations"
            :fields="selected"
            :summary="trial"
            :failure="failure"
            :invalid="invalid"
            @test="run(() => verify(true))"
          />
          <section v-else>
            <div class="dsbar">
              <h2>
                {{ name }}
                <small
                  >已启用 {{ selected.length }} / {{ fields.length }}</small
                >
              </h2>
              <label class="find"
                ><Search :size="16" /><input
                  type="search"
                  aria-label="搜索分析字段"
                  placeholder="列名、显示名或说明"
                  v-model="term"
              /></label>
            </div>
            <div class="dsbar">
              <div>
                按需启用字段。文本自动去除首尾空白，日期可按月归并。<br /><small
                  >「仅用于计算」的列可以在公式中引用，问数不会单独展示。请勿使用敏感明细。</small
                >
              </div>
              <label class="inline"
                ><input type="checkbox" v-model="only" />仅看已启用</label
              >
            </div>
            <label v-if="nodes.length > 1" class="inline source-scope"
              >字段来源<select v-model="originFilter" aria-label="字段来源">
                <option value="">全部来源</option>
                <option
                  v-for="(n, i) in nodes"
                  :key="n.side.ref.source"
                  :value="n.side.ref.source"
                >
                  {{ i ? "关联表 " + i : "主表" }} ·
                  {{ sourceName(n.side.ref.source) }}
                </option>
              </select></label
            >
            <div class="fieldrow heading">
              <span>来源列</span><span>字段角色</span><span>业务显示名</span
              ><span>默认汇总</span>
            </div>
            <div
              v-for="f in shown"
              :key="f.source + ':' + f.column"
              class="fieldrow"
              :class="{ included: f.role }"
            >
              <div>
                <b>{{ f.column }}</b
                ><small
                  >{{ tableTitle(f) + " · " + sourceName(f.source || "") }} ·
                  {{ meta(f)?.type }} {{ meta(f)?.description }}</small
                >
              </div>
              <select
                v-model="f.role"
                :disabled="repairs.some((r) => r.chosen === f)"
                :aria-label="tableTitle(f) + f.column + '角色'"
              >
                <option value="">不使用</option>
                <option value="input">仅用于计算</option>
                <option value="text">文本维度</option>
                <option value="day">日期 · 日</option>
                <option value="month">日期 · 月</option>
                <option v-if="!f.right" value="number">数值度量</option>
              </select>
              <input
                v-model="f.label"
                :disabled="!f.role"
                :aria-label="tableTitle(f) + f.column + '显示名'"
                maxlength="32"
              />
              <select
                v-if="f.role === 'number'"
                v-model="f.op"
                :aria-label="f.column + '汇总'"
              >
                <option v-for="(op, id) in operations" :key="id" :value="id">
                  {{ op }}
                </option></select
              ><small v-else>{{
                f.role === "input"
                  ? "仅供公式引用"
                  : f.role
                    ? "分组或筛选"
                    : "—"
              }}</small>
            </div>
            <div class="nothing" v-if="!shown.length">没有符合条件的字段</div>
          </section>
          <p class="warning" v-if="invalid">{{ invalid }}</p>
          <QualityEditor
            v-if="!invalid || ruleCount(quality)"
            v-model="quality"
            :fields="published"
          />
        </template>
        <section v-if="stage === 3 && preview">
          <div class="dsbar">
            <h2>{{ name }} · 发布前核对</h2>
            <small>待发布 v{{ spec.version + 1 }}</small>
          </div>
          <QualityReport
            v-model="qualityConfirmed"
            :report="preview.quality"
            :before="editing?.spec.quality"
            :after="spec.quality"
            :changed="preview.qualityChanged"
          />
          <div class="type-review" v-if="preview.typeChanges?.length">
            <h3>
              <TriangleAlert :size="16" />有
              {{ preview.typeChanges.length }} 个源列类型发生变化
            </h3>
            <p>请检查关联键、计算公式和汇总结果。发布后将使用下列新类型。</p>
            <div
              class="type-row"
              v-for="change in preview.typeChanges"
              :key="JSON.stringify([change.source, change.column])"
            >
              <div>
                <span>{{ sourceName(change.source) }}</span> ·
                <code>{{ change.column }}</code>
              </div>
              <div class="type-delta">
                <span>原 {{ change.before }}</span
                ><ArrowRight :size="14" /><b>新 {{ change.after }}</b>
              </div>
            </div>
            <label
              ><input
                type="checkbox"
                v-model="typeConfirmed"
              />已核对并接受本次源列类型变化</label
            >
          </div>
          <p class="type-legacy" v-else-if="preview.missingBaseline">
            原版本缺少类型记录，本次无法对比。发布后将建立源列类型记录。
          </p>
          <div
            v-if="preview.missingFields?.length"
            class="type-review mapping-review"
          >
            <h3>
              <TriangleAlert :size="16" />原表缺少
              {{ preview.missingFields.length }} 个已用字段
            </h3>
            <p>按原业务名核对当前绑定。移除或更名可能影响公式与历史引用。</p>
            <div
              v-for="m in preview.missingFields"
              :key="m.label"
              class="type-row"
            >
              <div>
                {{ sourceName(m.source) }} · <b>{{ m.label }}</b>
              </div>
              <div class="type-delta">
                <span>{{ m.column }} {{ m.before }}</span
                ><ArrowRight :size="14" /><b
                  >{{ m.target || "原业务名已移除" }} {{ m.after }}</b
                >
              </div>
            </div>
            <label
              ><input
                type="checkbox"
                v-model="mappingConfirmed"
              />已核对缺失字段的匹配与移除</label
            >
          </div>
          <RevisionCheck
            v-if="editing && preview.sourceChanges?.length"
            v-model="sourceConfirmed"
            :changes="preview.sourceChanges"
            :current="spec"
            :prior="editing.spec"
            :source-name="sourceName"
          />
          <TransferReview
            v-if="editing && preview.transfer"
            :change="preview.transfer"
            :members="preview.members"
            :prior="editing.spec"
            :current="spec"
            :source-name="sourceName"
            v-model:confirmed="transferConfirmed"
            v-model:shared="readersConfirmed"
          />
          <div
            v-if="action && preview.receipt && editing"
            class="correction-proof batch-proof"
            :class="{ removal: action.kind === 'remove' }"
          >
            <div>
              <b
                >{{ editing.spec.name }} · {{ verb }} v{{
                  action.version
                }}
                涉及的 {{ preview.receipt.rows }} 行</b
              >
              <span
                >当前 {{ editing.summary.rows }} 行 → 发布后
                {{ preview.summary.rows }} 行</span
              >
            </div>
            <small
              >{{ preview.receipt.rule.keys.join(" + ") }} ·
              {{ preview.receipt.partitions }} 组。{{
                action.kind === "remove"
                  ? "其他批次保持不变，可从移除记录恢复。"
                  : "沿用原批次的关联结果。"
              }}本次使用历史快照，不会修改文件或重读业务库。</small
            >
            <label
              ><input
                type="checkbox"
                v-model="batchConfirmed"
                :aria-label="'确认' + verb + '范围'"
              />已核对变更范围，确认{{ verb }}这批数据并发布 v{{
                editing.version + 1
              }}</label
            >
          </div>
          <div v-else-if="removed && editing" class="correction-proof">
            <div>
              <b
                >更正 v{{ removed.version }} · 保留其他
                {{ editing.summary.rows - removed.rows }} 行</b
              >
              <span
                >原批 {{ removed.rows }} 行 → 更正后
                {{ preview.batch?.rows }} 行</span
              >
              <span v-if="preview.batch?.totals.length"
                >{{ measures[0].label }}合计
                {{ removed.firstTotal ?? "无值" }} →
                {{
                  preview.batch.totals[0].count
                    ? preview.batch.totals[0].sum
                    : "无值"
                }}</span
              >
            </div>
            <small
              >{{ preview.receipt?.rule.keys.join(" + ") }} ·
              {{ preview.receipt?.partitions }}
              组与原批范围一致。下方对比的是数据集整体变化。</small
            >
            <label
              ><input
                type="checkbox"
                v-model="correctionConfirmed"
                aria-label="确认更正范围"
              />已核对 v{{
                removed.version
              }}
              的完整更正文件，确认替换这批数据</label
            >
          </div>
          <div v-else-if="preview.receipt && editing" class="append-proof">
            <strong
              >保留 {{ editing.summary.rows }} 行 ＋ 本批
              {{ preview.receipt.rows }} 行 ＝ 发布
              {{ preview.summary.rows }} 行</strong
            >
            <span
              >{{
                preview.receipt.rule.mode === "unique" ? "逐行唯一" : "整批防重"
              }}
              · {{ preview.receipt.rule.keys.join(" + ") }} ·
              {{ preview.receipt.partitions }} 组与上版无重叠</span
            >
          </div>
          <div class="facts">
            <div>
              主表行数<b>{{ preview.summary.rows }}</b>
            </div>
            <div v-if="nodes.length > 1">
              全部命中<b
                >{{ preview.summary.matched }} / {{ preview.summary.rows }}</b
              >
            </div>
            <div>
              组合分组<b>{{ preview.summary.groups }}</b>
            </div>
            <div>
              分析字段<b>{{ published.length }}</b>
            </div>
          </div>
          <DatasetDelta
            v-if="editing && preview.delta"
            :prior="editing"
            :summary="preview.summary"
            :delta="preview.delta"
            :appending="appending"
            :batch-label="action ? verb + ' v' + action.version : undefined"
            :correcting="removed?.version"
            :compare="compare"
          />
          <div class="ds-two">
            <div>
              <template v-if="preview.summary.matches?.length">
                <h3>逐表核对</h3>
                <div
                  v-for="(m, i) in preview.summary.matches"
                  :key="m.source"
                  class="match-line"
                >
                  <b
                    >{{ sourceName(spec.links![i].parent) }} →
                    {{ sourceName(m.source) }}</b
                  >
                  <div>
                    <span
                      >命中 {{ m.matched }} / {{ preview.summary.rows }}</span
                    ><span :class="{ warning: m.missing }"
                      >未匹配 {{ m.missing }}</span
                    ><span :class="{ warning: m.upstream }"
                      >上游缺失 {{ m.upstream }}</span
                    >
                  </div>
                  <div class="meter">
                    <i
                      :style="{
                        width: (100 * m.matched) / preview.summary.rows + '%',
                      }"
                    ></i>
                  </div>
                </div>
              </template>
              <h3>字段质量</h3>
              <div
                class="quality-line"
                v-for="(f, i) in published"
                :key="f.label"
              >
                <span
                  >{{ f.label }} <small>{{ f.column }}</small></span
                ><span>空值 {{ preview.summary.blanks[i] }}</span>
              </div>
            </div>
            <div>
              <h3>
                {{
                  action
                    ? "发布后独立控制数"
                    : appending
                      ? "本批独立控制数"
                      : "独立控制数"
                }}
              </h3>
              <p v-if="action">
                请按业务台账核算{{ verb }}后的完整数据集，填入全部行数及合计。
              </p>
              <p v-else-if="removed">
                只填本次更正文件的行数和合计，不含其他批次。请从来源系统独立核算。
              </p>
              <p v-else-if="appending">
                只填本次新增文件的行数和合计，勿计入上版。发布时会重新核对。
              </p>
              <p v-else>请从来源系统独立统计。发布时将重新读取并核对来源。</p>
              <label
                >{{ action ? "发布后" : appending ? "本批" : "源端" }}行数<input
                  type="number"
                  min="1"
                  max="10000"
                  v-model="count"
              /></label>
              <label v-if="control?.totals[0]?.count"
                >{{ action ? "发布后" : appending ? "本批" : "源端"
                }}{{ measures[0].label }}合计<input
                  v-model="total"
                  inputmode="decimal"
                  placeholder="合计值，不含空值"
              /></label>
              <label v-if="secondControl"
                >{{ action ? "发布后" : appending ? "本批" : "源端"
                }}{{ measures[firstDerived].label }}合计<input
                  v-model="calculatedTotal"
                  inputmode="decimal"
                  placeholder="按相同公式独立计算"
              /></label>
              <div
                v-for="(m, i) in measures"
                :key="m.label"
                class="quality-line"
              >
                <span
                  >{{ m.label }} · 非空 {{ control!.totals[i].count }} 行</span
                ><b
                  >合计
                  {{
                    control!.totals[i].count ? control!.totals[i].sum : "—"
                  }}</b
                >
              </div>
            </div>
          </div>
          <details v-if="calculations.length" class="calc-recap">
            <summary>核对 {{ calculations.length }} 个计算字段的口径</summary>
            <div class="quality-line" v-for="c in calculations" :key="c.label">
              <b>{{ c.label }}</b
              ><code>{{ c.formula }}</code
              ><small>{{ c.description }}</small>
            </div>
          </details>
          <p>
            发布后{{
              readers.length
                ? "另有 " + readers.length + " 位指定用户可在权限内问数"
                : "仅自己可问数"
            }}。不会切换销售批次。
            <span
              v-if="!preview.transfer && preview.members.length"
              class="reader-summary"
              >{{
                preview.members
                  .map((m) =>
                    [m.name, m.account, "编号 " + m.id]
                      .filter(Boolean)
                      .join(" · "),
                  )
                  .join("、")
              }}</span
            >
          </p>
        </section>
        <div class="dsfoot">
          <button v-if="action" @click="run(() => open(editing))">
            <ArrowLeft :size="15" />取消预览
          </button>
          <button v-else-if="stage > 1" @click="start(stage - 1)">
            <ArrowLeft :size="15" />上一步</button
          ><small v-else>最多 10,000 行 / 表 · 24 个分析字段</small>
          <button
            v-if="stage === 1"
            class="primary"
            :disabled="appending ? !appendReady : !ready"
            @click="appending ? start(2) : configure()"
          >
            {{
              correction
                ? "核对原批范围"
                : appending
                  ? "设置防重规则"
                  : "配置字段"
            }}
            <ArrowRight :size="15" />
          </button>
          <button
            v-if="stage === 2"
            class="primary"
            :disabled="
              appending
                ? !rule.keys.length
                : !!invalid || !!qualityError(quality, published)
            "
            @click="run(verify)"
          >
            预览并核对 <ArrowRight :size="15" />
          </button>
          <button
            v-if="stage === 3 && canPublish"
            class="primary"
            :disabled="
              (!!preview?.quality && !preview.quality.passed) ||
              (preview?.qualityChanged && !qualityConfirmed) ||
              (!!action && !batchConfirmed) ||
              (!!removed && !correctionConfirmed) ||
              (!!preview?.transfer &&
                (!transferConfirmed ||
                  (readers.length > 0 && !readersConfirmed))) ||
              (!!preview?.sourceChanges?.length && !sourceConfirmed) ||
              (!!preview?.missingFields?.length && !mappingConfirmed) ||
              (!!preview?.typeChanges?.length && !typeConfirmed) ||
              !count ||
              (!!control?.totals[0]?.count && !total.trim()) ||
              (secondControl && !calculatedTotal.trim())
            "
            @click="run(save, '通用数据集已发布')"
          >
            {{
              action
                ? "确认" + verb
                : removed
                  ? "确认更正"
                  : appending
                    ? "确认追加"
                    : "确认发布"
            }}
          </button>
        </div>
      </fieldset></template
    >
  </div>
</template>
