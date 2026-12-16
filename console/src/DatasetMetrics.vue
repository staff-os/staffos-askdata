<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { askDiscard, afterLeave } from "./leave";
import { computed, onMounted, ref, watch } from "vue";
import {
  ArrowLeft,
  ArrowRight,
  Check,
  Calculator,
  ChartNoAxesCombined,
  History,
  Plus,
  Search,
  Send,
  RefreshCw,
  GitBranch,
  FilePenLine,
} from "lucide-vue-next";
import { allowed, api, busy, run, loadPage, error, type Catalog } from "./api";
import { time } from "./sources/model";
import type { Choice } from "./datasets";
import {
  type Ticket,
  periodText,
  statusAt,
  warning,
  type Workspace,
  type Preview,
  type Rule,
  type Kind,
  types,
  ops,
  atTime,
  dimensionCount,
  axes,
  kind,
  includes,
  explain,
  formula,
  label,
  fresh,
  diff,
} from "./indicators";
import IndicatorAliases from "./IndicatorAliases.vue";
import MetricRange from "./MetricRange.vue";
import { alignRange, rangeOf, rangeSize, setRange } from "./metricFilter";
import IndicatorImpact from "./IndicatorImpact.vue";
import IndicatorTransfer from "./IndicatorTransfer.vue";
import type { Transfer } from "./indicators";
import IndicatorProof from "./IndicatorProof.vue";
import "./dataset.css";
const confirmAction = useConfirmation();
const props = defineProps<{
  dataset: Choice;
  cat: Catalog;
  refresh: () => Promise<void>;
}>();
defineEmits<{ ask: [id: string, measure: string] }>();
const state = ref<Workspace>();
const carrying = ref(false);
const chooser = ref<InstanceType<typeof IndicatorTransfer>>();
const transfer = ref<Transfer>();
const sourcePlan = computed(() =>
  state.value?.previous?.items.find((p) => p.id === transfer.value?.id),
);
function carry(rule: Rule, ref: Transfer) {
  start("new");
  carrying.value = false;
  form.value = rule;
  group.value = rule.axes[0] ?? "";
  transfer.value = ref;
  saved.value = "";
}
function choices(side: "left" | "right") {
  const original = sourcePlan.value?.[side];
  return original
    ? selectable.value.filter((p) => p.rule.code === original.rule.code)
    : selectable.value;
}
const tab = ref(0),
  search = ref(""),
  category = ref(""),
  selected = ref(""),
  reason = ref("");
const live = computed(
  () => state.value?.registered?.items ?? state.value?.live.items ?? [],
);
const timing = ref("");
const at = computed(() => state.value?.asOf || "");
function activeFor(code?: string) {
  return state.value?.live.items.find((p) => p.rule.code === code);
}
function setDate(key: "start" | "end", event: Event) {
  const next = {
    start: "",
    end: "",
    ...form.value.validity,
    [key]: (event.target as HTMLInputElement).value,
  };
  if (!next.start && !next.end) delete form.value.validity;
  else form.value.validity = next;
}
const tabs = computed(() => [
  {
    name: "已发布",
    items: live.value.map((p) => ({
      id: p.id,
      rule: p.rule,
      plan: p,
      ticket: null as Ticket | null,
    })),
  },
  ...[state.value?.drafts, state.value?.pending, state.value?.history].map(
    (list, i) => ({
      name: ["私人草稿", "待复核", "历史记录"][i],
      items: (list || []).map((t) => ({
        id: t.id,
        rule: t.form.rule,
        plan: t.plan,
        ticket: t,
      })),
    }),
  ),
]);
const entries = computed(() => tabs.value[tab.value].items);
const domains = computed(() => [
  ...new Set(entries.value.map((e) => e.rule.domain).filter(Boolean)),
]);
const filtered = computed(() =>
  entries.value.filter(
    (e) =>
      (!category.value || e.rule.domain === category.value) &&
      (!timing.value || statusAt(e.rule, at.value) === timing.value) &&
      [
        e.rule.name,
        e.rule.code,
        e.rule.owner,
        e.rule.domain,
        ...(e.rule.aliases || []),
      ].some((v) =>
        v.toLowerCase().includes(search.value.trim().toLowerCase()),
      ),
  ),
);
const current = computed(
  () =>
    filtered.value.find((e) => e.id === selected.value) || filtered.value[0],
);
const chosen = computed(() => current.value?.plan);
const active = computed(() => activeFor(current.value?.rule.code));
const ticket = computed(() => current.value?.ticket);
const prior = computed(() =>
  live.value.find((p) => p.rule.code === current.value?.rule.code),
);
const downstream = computed(() =>
  live.value.filter(
    (p) =>
      p.rule.code !== current.value?.rule.code &&
      includes(p, current.value?.rule.code || ""),
  ),
);
const difference = computed(() =>
  chosen.value && prior.value ? diff(prior.value, chosen.value) : [],
);
const editing = ref(false),
  group = ref(""),
  baseline = ref(""),
  revision = ref(""),
  origin = ref(""),
  saved = ref("");
const form = ref<Rule>(fresh(props.dataset.fields)),
  trial = ref<Preview>();
const dimensions = computed(() => axes(props.dataset.fields));
const calendars = computed(() =>
  props.dataset.fields.filter((f) => f.role === "day" || f.role === "month"),
);
const measures = computed(() =>
  props.dataset.fields.filter((f) => f.role === "number"),
);
const range = computed(() => rangeOf(form.value));
const editingKind = computed(() => kind(form.value.op));
const binary = computed(() => editingKind.value === "复合");
const selectable = computed(() =>
  live.value.filter(
    (p) =>
      !includes(p, form.value.code) &&
      (binary.value ? p.rule.unit !== "%" : !p.left),
  ),
);
const left = computed(() =>
  origin.value
    ? chosen.value?.left
    : live.value.find((p) => p.id === form.value.left),
);
const right = computed(() =>
  origin.value
    ? chosen.value?.right
    : live.value.find((p) => p.id === form.value.right),
);
const available = computed(() =>
  axes(props.dataset.fields, left.value, right.value),
);
const computedUnit = computed(() =>
  ["percent", "filter", "add", "subtract"].includes(form.value.op),
);
const canReview = computed(
  () =>
    allowed(props.cat, "definition:approve") &&
    ticket.value?.author !== props.cat.user,
);
const frozen = computed(() => !!origin.value);
const locked = computed(
  () =>
    !!baseline.value || !!revision.value || frozen.value || !!transfer.value,
);
const url = (suffix = "") =>
  "definitions" +
  suffix +
  "?scope=metrics&dataset=" +
  encodeURIComponent(props.dataset.id);
function snap() {
  return JSON.stringify([form.value, group.value]);
}
function canLeave() {
  if (carrying.value) return chooser.value?.canLeave() ?? true;
  return (
    !editing.value ||
    saved.value === snap() ||
    askDiscard("指标修改", "离开后，本次未保存的指标口径和公式将丢失。")
  );
}
defineExpose({ canLeave });
watch(
  [form, group],
  () => {
    trial.value = undefined;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
watch(current, () => {
  reason.value = "";
});
function show(i: number, id = "") {
  carrying.value = false;
  transfer.value = undefined;
  tab.value = i;
  selected.value = id;
  category.value = "";
  timing.value = "";
  search.value = "";
  reason.value = "";
  editing.value = false;
  trial.value = undefined;
  error.value = "";
}
async function load(next?: number, id = "", refresh = false) {
  if (refresh) await props.refresh();
  const data = await api<Workspace>(url());
  if (data.version !== props.dataset.version)
    throw Error("数据集已更新，请刷新");
  state.value = data;
  show(next ?? (data.pending?.length ? 2 : 0), id);
}
onMounted(() => loadPage(() => load()));
function start(action: "new" | "edit" | "draft" | "restore") {
  const row = current.value;
  const d = action === "draft" ? row.ticket : null;
  const initial = action === "new" ? fresh(props.dataset.fields) : row.rule;
  form.value = JSON.parse(JSON.stringify(initial));
  origin.value = action === "restore" ? row.id : d?.form.origin || "";
  transfer.value = d?.form.transfer;
  revision.value = d?.id || "";
  baseline.value = action === "new" ? "" : prior.value?.id || "";
  group.value = d?.form.group ?? initial.axes[0] ?? "";
  trial.value = undefined;
  error.value = "";
  saved.value = snap();
  editing.value = true;
  window.scrollTo(0, 0);
}
function type(k: Kind) {
  const f = form.value;
  const def = fresh(props.dataset.fields);
  delete f.predicate;
  f.condition = k === "衍生" ? { field: "", value: "" } : null;
  f.op = k === "基础" ? def.op : k === "衍生" ? "filter" : "divide";
  f.left = k === "基础" ? def.left : "";
  f.right = "";
  f.unit = k === "基础" ? def.unit : "";
  f.scale = k === "基础" ? def.scale : 2;
  changed();
}
function changed() {
  const f = form.value;
  if (atTime(f.op)) {
    if (!calendars.value.some((c) => c.label === f.timeField))
      f.timeField = calendars.value[0]?.label || "";
  } else delete f.timeField;
  if (dimensionCount(f.op)) {
    if (!dimensions.value.includes(f.left)) f.left = dimensions.value[0] || "";
    f.unit = f.op === "distinct" ? "个" : "条";
    f.scale = 0;
  } else if (f.op === "count") {
    f.left = "记录数";
    f.unit = "条";
    f.scale = 0;
  } else if (
    editingKind.value === "基础" &&
    !measures.value.some((item) => item.label === f.left)
  ) {
    f.left = measures.value[0]?.label || "";
    f.unit = "";
    f.scale = 2;
  }
  if (f.op === "percent") f.unit = "%";
  else if (computedUnit.value) f.unit = left.value?.rule.unit || "";
  else if (f.op === "divide")
    f.unit =
      left.value && right.value
        ? left.value.rule.unit + "/" + right.value.rule.unit
        : "";
  if (range.value)
    setRange(f, alignRange(range.value, left.value?.rule.axes || []));
  f.axes = [...available.value];
  group.value = f.axes[0] || "";
}
function body() {
  return {
    version: props.dataset.version,
    revision: revision.value,
    origin: origin.value,
    transfer: transfer.value,
    base: baseline.value,
    group: group.value,
    rule: form.value,
    stamp: trial.value?.stamp || "",
  };
}
async function preview() {
  trial.value = undefined;
  trial.value = await api<Preview>(url("/preview"), body());
}
async function save(action: "draft" | "submit" | "discard") {
  const result = await api<{ id: string }>(url() + "&action=" + action, body());
  await load(action === "submit" ? 2 : 1, result.id);
}
async function discard() {
  if (
    await confirmAction(
      "删除指标草稿",
      "这份私人草稿将永久删除，已发布的指标不受影响。",
      "删除草稿",
      "danger",
    )
  )
    run(() => save("discard"), "已删除草稿");
}
async function decide(approve: boolean) {
  const t = ticket.value;
  if (
    !t ||
    !(await confirmAction(
      approve ? "发布指标" : "退回指标申请",
      approve
        ? "按送审版本发布，生效时间以该版本的设置为准。"
        : "申请人将收到修改意见，本次申请不会发布。",
      approve ? "通过并发布" : "退回申请",
      approve ? "review" : "warning",
    ))
  )
    return;
  run(
    async () => {
      await api(url("/review"), {
        approve,
        reason: reason.value.trim(),
        id: t.id,
        version: props.dataset.version,
        code: t.form.rule.code,
      });
      await load(approve ? 0 : 3, t.id, true);
    },
    approve ? "指标已发布" : "已退回",
  );
}
</script>
<template>
  <div class="ds indicators">
    <div class="title">
      <div>
        <h1>
          {{
            editing
              ? frozen
                ? "恢复指标"
                : baseline
                  ? "更新指标"
                  : transfer
                    ? "续接指标"
                    : "新建指标"
              : "指标管理"
          }}
        </h1>
        <small
          >{{ dataset.name }} · 数据集 v{{ dataset.version }} ·
          {{ time(dataset.time) }} 发布</small
        >
      </div>
      <div class="row" v-if="!editing && !carrying">
        <button
          v-if="state?.previous && state.edit"
          :disabled="busy"
          @click="carrying = true"
        >
          <GitBranch :size="15" />续接旧版指标
        </button>
        <button :disabled="busy" @click="run(() => load(undefined, '', true))">
          <RefreshCw :size="15" />刷新指标
        </button>
        <button
          class="primary"
          v-if="state?.edit"
          :disabled="busy"
          @click="start('new')"
        >
          <Plus :size="16" />新建指标
        </button>
      </div>
      <button
        v-else-if="editing"
        :disabled="busy"
        @click="afterLeave(canLeave(), () => show(tab, selected))"
      >
        <ArrowLeft :size="16" />返回指标目录
      </button>
    </div>
    <fieldset v-if="state" :disabled="busy">
      <IndicatorTransfer
        v-if="carrying && state.previous"
        ref="chooser"
        :source="state.previous"
        :state="state"
        :fields="dataset.fields"
        @apply="carry"
        @open="show"
        @back="carrying = false"
      />
      <template v-else-if="!editing">
        <div class="tabs">
          <template v-for="(t, i) in tabs" :key="t.name">
            <button
              v-if="i === 0 || (i === 1 ? state.edit : state.pending)"
              :aria-label="t.name"
              :aria-pressed="tab === i"
              @click="show(i)"
            >
              {{ t.name }} <span>{{ t.items.length }}</span>
            </button>
          </template>
        </div>
        <section v-if="!entries.length" class="empty">
          <ChartNoAxesCombined :size="34" />
          <h2>
            {{ tab === 0 ? "还没有生效的指标" : "暂无" + tabs[tab].name }}
          </h2>
          <p v-if="tab === 0 && state.edit">
            先汇总一列数据，再添加固定条件，或组合两项指标。提交前可以按指定维度核对总计和分项。
          </p>
          <p v-if="!tab && state.edit">
            请先将另一位有复核权限的同事加入数据集授权名单。
          </p>
        </section>
        <div class="columns" v-else>
          <section class="list">
            <div class="filters">
              <label class="find"
                ><Search :size="15" /><input
                  type="search"
                  v-model="search"
                  aria-label="搜索数据集指标"
                  placeholder="名称、同义词、编码或负责人"
              /></label>
              <select aria-label="筛选指标分类" v-model="category">
                <option value="">全部分类</option>
                <option v-for="d in domains" :key="d">{{ d }}</option>
              </select>
            </div>
            <div v-if="!tab && at" class="period-filter">
              <select aria-label="按有效状态筛选" v-model="timing">
                <option value="">全部有效状态</option>
                <option v-for="v in ['生效中', '待生效', '已到期']" :key="v">
                  {{ v }}
                </option>
              </select>
              <small>北京时间 {{ at.replace("T", " ") }}</small>
            </div>
            <button
              v-for="e in filtered"
              :key="e.id"
              :aria-pressed="current?.id === e.id"
              @click="selected = e.id"
            >
              <b>{{ e.rule.name || e.rule.code }}</b
              ><span
                >{{ kind(e.rule.op) }} ·
                {{ e.plan ? "v" + e.plan.version : e.ticket?.state }}</span
              >
              <small
                >{{ e.rule.domain }} / {{ e.rule.code }} · {{ e.rule.unit }}
                {{
                  tab === 3
                    ? e.ticket?.state
                    : !tab && at
                      ? statusAt(e.rule, at)
                      : ""
                }}</small
              >
            </button>
            <p v-if="!filtered.length">没有匹配的指标</p>
          </section>
          <div v-if="current" class="content">
            <section>
              <div class="dsbar">
                <h2>
                  <Calculator :size="18" />{{
                    current.rule.name || current.rule.code
                  }}
                  <small v-if="chosen">v{{ chosen.version }}</small>
                </h2>
                <div class="actions">
                  <button
                    v-if="tab === 0 && state.edit"
                    :disabled="
                      !!state.pending?.some(
                        (p) => p.form.rule.code === current.rule.code,
                      ) ||
                      !!state.drafts?.some(
                        (p) => p.form.rule.code === current.rule.code,
                      )
                    "
                    @click="start('edit')"
                  >
                    <FilePenLine :size="15" />更新口径
                  </button>
                  <button
                    v-if="tab === 1"
                    class="primary"
                    @click="start('draft')"
                  >
                    继续编辑
                  </button>
                  <button
                    v-if="tab === 0 && active"
                    class="primary"
                    @click="$emit('ask', dataset.id, active.rule.name)"
                  >
                    {{
                      active.id === current.id
                        ? "去问数"
                        : "按 v" + active.version + " 问数"
                    }}
                    <ArrowRight :size="15" />
                  </button>
                  <button
                    v-if="
                      tab === 3 &&
                      state.edit &&
                      ticket?.state === '已发布' &&
                      allowed(cat, 'definition:restore') &&
                      prior?.id !== current.id
                    "
                    @click="start('restore')"
                  >
                    <History :size="15" />恢复此版
                  </button>
                </div>
              </div>
              <p>{{ current.rule.description }}</p>
              <p v-if="current.rule.aliases?.length" class="alias-list">
                <b>同义词</b>　{{ current.rule.aliases.join("、") }}
              </p>
              <div v-if="ticket?.form.transfer" class="availability">
                续接自数据集 v{{ ticket.form.transfer.version }} ·
                {{ ticket.form.rule.code
                }}<small>请依据本版字段、上游公式和试算结果核对口径。</small>
              </div>
              <div class="availability">
                <div class="dsbar">
                  <b>口径有效期 · 北京时间</b
                  ><span
                    v-if="!tab && at"
                    :class="{ future: statusAt(current.rule, at) !== '生效中' }"
                    >{{ statusAt(current.rule, at) }}</span
                  >
                </div>
                <div>{{ periodText(current.rule) }}</div>
                <small v-if="!tab && active && active.id !== current.id"
                  >当前供数 · {{ label(active) }} · {{ explain(active)
                  }}<br />{{ warning(current.rule, at, active)
                  }}<template v-if="active.rule.aliases?.length"
                    ><br />当前可问　{{
                      active.rule.aliases.join("、")
                    }}</template
                  ></small
                >
                <small v-else-if="!tab && !active"
                  >当前暂停供数，问数与依赖该指标的看板暂不可用。</small
                >
                <small v-else-if="tab === 2">{{
                  warning(current.rule, at, active)
                }}</small>
              </div>
              <div class="expression" v-if="chosen">
                <b>{{ explain(chosen) }}</b>
                <small
                  >{{ kind(current.rule.op) }}指标 · {{ current.rule.unit }} ·
                  保留 {{ current.rule.scale }} 位小数</small
                >
              </div>
              <div class="facts">
                <span><small>指标编码</small>{{ current.rule.code }}</span>
                <span
                  ><small>分类 / 负责人</small>{{ current.rule.domain }} /
                  {{ current.rule.owner }}</span
                >
                <span
                  ><small>适用维度</small
                  >{{ current.rule.axes.join("、") || "仅总计" }}</span
                >
              </div>
              <p v-if="ticket">
                {{ ticket.state }} · {{ time(ticket.reviewed || ticket.time) }}
                {{ ticket.reason }}
              </p>
              <div
                v-if="chosen && prior && chosen.id !== prior.id"
                class="diff"
              >
                <h3>与最新发布版 v{{ prior.version }} 对比</h3>
                <div v-for="d in difference" :key="d.key">
                  <small>{{ d.key }}</small
                  ><del>{{ d.old }}</del
                  ><span>{{ d.now }}</span>
                </div>
                <p v-if="!difference.length">业务定义与当前版本一致</p>
              </div>
            </section>
            <section v-if="ticket?.report && chosen">
              <h3>送审试算</h3>
              <IndicatorProof :plan="chosen" :report="ticket.report" />
              <IndicatorImpact
                v-if="ticket.impact"
                :impact="ticket.impact"
                :plan="chosen"
                :total="ticket.report.total"
                archived
              />
              <p v-else>早期申请未保存影响试算。</p>
            </section>
            <section v-if="tab === 2 && ticket">
              <p v-if="!canReview">本人提交，等待其他人复核</p>
              <template v-else
                ><label
                  >复核意见<input
                    maxlength="160"
                    placeholder="退回时请填写原因"
                    v-model="reason"
                /></label>
                <div class="actions">
                  <button :disabled="!reason.trim()" @click="decide(false)">
                    退回修改</button
                  ><button class="primary" @click="decide(true)">
                    <Check :size="15" />通过并发布
                  </button>
                </div></template
              >
            </section>
            <section v-if="chosen" class="lineage">
              <h3><GitBranch :size="16" />依赖关系</h3>
              <small>本版使用的来源</small>
              <p v-if="!chosen.left">
                {{ dataset.name }} v{{ dataset.version }} ·
                {{ chosen.rule.left }}
              </p>
              <template
                v-for="dep in [chosen.left, chosen.right]"
                :key="dep?.id"
              >
                <div v-if="dep">
                  <b>{{ label(dep) }}</b> · {{ explain(dep)
                  }}<small>{{ periodText(dep.rule) }}</small>
                  <small v-if="!live.some((p) => p.id === dep.id)"
                    >已锁定历史版本</small
                  >
                </div>
              </template>
              <small>引用此编码的已发布指标 · {{ downstream.length }}</small>
              <div v-for="p in downstream" :key="p.id">
                {{ label(p) }} · {{ explain(p) }}
              </div>
            </section>
          </div>
        </div>
      </template>
      <template v-else>
        <div class="columns creation">
          <section>
            <fieldset :disabled="frozen">
              <h2>定义口径</h2>
              <div class="types">
                <button
                  v-for="k in types"
                  :key="k"
                  :aria-label="k + '指标'"
                  :disabled="!!transfer"
                  :aria-pressed="editingKind === k"
                  @click="type(k)"
                >
                  {{ k }}指标<small>{{
                    k === "基础"
                      ? "汇总字段"
                      : k === "衍生"
                        ? "限定业务范围"
                        : "组合指标"
                  }}</small>
                </button>
              </div>
              <div class="grid">
                <label
                  >指标名称<input
                    maxlength="32"
                    v-model="form.name"
                    placeholder="例如，综合单价"
                /></label>
                <label
                  >指标编码<input
                    :disabled="locked"
                    maxlength="32"
                    v-model="form.code"
                    placeholder="例如，unit_price"
                /></label>
                <label
                  >业务分类<input
                    maxlength="74"
                    v-model="form.domain"
                    placeholder="供应链 / 库存"
                /></label>
                <label
                  >负责人<input
                    maxlength="40"
                    v-model="form.owner"
                    placeholder="填写责任人或团队"
                /></label>
              </div>
              <label
                >业务定义<input
                  maxlength="160"
                  v-model="form.description"
                  placeholder="说明计算范围和使用场景"
              /></label>
              <IndicatorAliases
                :name="form.name"
                :axis="form.axes[0]"
                :aliases="form.aliases"
                @change="form.aliases = $event"
              />
              <h3>计算方式</h3>
              <div class="grid" v-if="editingKind === '基础'">
                <label
                  >统计方法<select
                    aria-label="统计方法"
                    :disabled="!!transfer"
                    v-model="form.op"
                    @change="changed"
                  >
                    <option
                      v-for="op in [
                        'sum',
                        'avg',
                        'max',
                        'min',
                        'count',
                        'nonempty',
                        'distinct',
                        'firstAt',
                        'lastAt',
                        'avgAt',
                      ] as const"
                      :key="op"
                      :value="op"
                      :disabled="
                        dimensionCount(op)
                          ? !dimensions.length
                          : (atTime(op) && !calendars.length) ||
                            (op !== 'count' && !measures.length)
                      "
                    >
                      {{ ops[op] }}
                    </option>
                  </select></label
                >
                <label v-if="dimensionCount(form.op)"
                  >计数维度<select aria-label="计数维度" v-model="form.left">
                    <option v-for="field in dimensions" :key="field">
                      {{ field }}
                    </option>
                  </select></label
                >
                <label v-else-if="form.op !== 'count'"
                  >来源度量<select aria-label="来源度量" v-model="form.left">
                    <option v-for="f in measures" :key="f.label">
                      {{ f.label }}
                    </option>
                  </select></label
                >
                <template v-if="atTime(form.op)">
                  <label
                    >取数时间字段<select
                      v-model="form.timeField"
                      aria-label="取数时间字段"
                    >
                      <option
                        v-for="c in calendars"
                        :value="c.label"
                        :key="c.label"
                      >
                        {{ c.label }} · {{ c.role === "day" ? "按日" : "按月" }}
                      </option>
                    </select></label
                  >
                  <small class="time-help" v-if="form.op === 'avgAt'"
                    >先按{{
                      calendars.find((c) => c.label === form.timeField)
                        ?.role === "month"
                        ? "月"
                        : "日"
                    }}合计，再对各期等权求平均。零值参与，时间为空、整期无值或缺报均不计入分母。</small
                  >
                  <small v-else class="time-help"
                    >先筛选，再取{{
                      form.op === "firstAt" ? "最早" : "最晚"
                    }}有记录的{{
                      calendars.find((c) => c.label === form.timeField)
                        ?.role === "month"
                        ? "月份"
                        : "日期"
                    }}，合计该期所有记录。时间为空的行不参与计算。</small
                  >
                </template>
                <small
                  style="grid-column: 1/-1"
                  v-else-if="!calendars.length || !measures.length"
                  >时点合计和逐期平均需要数值度量和日期或月份维度，请在数据集里配置。</small
                >
                <small
                  style="grid-column: 1/-1"
                  v-if="dimensionCount(form.op)"
                  >{{
                    form.op === "distinct"
                      ? "排除空值，相同值只计一次。总计在全部命中行中重新去重。"
                      : "排除空值，重复出现的值按记录行数计入。"
                  }}</small
                >
                <small style="grid-column: 1/-1" v-else-if="!dimensions.length"
                  >发布文本或日期维度后可使用非空计数和去重计数。</small
                >
              </div>
              <template v-else>
                <p v-if="!selectable.length && !frozen">
                  请先发布可引用的基础指标。不会列出当前指标及依赖它的指标。
                </p>
                <label
                  >{{ binary ? "左侧指标" : "引用指标"
                  }}<select
                    :aria-label="binary ? '左侧指标' : '引用指标'"
                    v-model="form.left"
                    @change="changed"
                  >
                    <option value="">选择已发布的指标</option>
                    <option
                      v-if="
                        form.left &&
                        !choices('left').some((p) => p.id === form.left)
                      "
                      :value="form.left"
                      disabled
                    >
                      {{ frozen ? label(left) : "引用已变更，请重新选择" }}
                    </option>
                    <option
                      v-for="p in choices('left')"
                      :key="p.id"
                      :value="p.id"
                    >
                      {{ label(p) }} · {{ p.rule.unit }}
                    </option>
                  </select></label
                >
                <MetricRange
                  v-if="range"
                  :group="range"
                  :axes="left?.rule.axes || []"
                  :options="state.options"
                  path="root"
                  :depth="1"
                  :total="rangeSize(range)"
                  @change="setRange(form, $event)"
                />
                <div class="grid" v-if="binary">
                  <label
                    >运算<select
                      aria-label="指标运算"
                      :disabled="!!transfer"
                      v-model="form.op"
                      @change="changed"
                    >
                      <option value="divide">÷ 相除</option>
                      <option value="percent">÷ 占比 (%)</option>
                      <option value="add">+ 相加</option>
                      <option value="subtract">− 相减</option>
                    </select></label
                  >
                  <label
                    >右侧指标<select
                      aria-label="右侧指标"
                      v-model="form.right"
                      @change="changed"
                    >
                      <option value="">选择已发布的指标</option>
                      <option
                        v-if="
                          form.right &&
                          !choices('right').some((p) => p.id === form.right)
                        "
                        :value="form.right"
                        disabled
                      >
                        {{ frozen ? label(right) : "引用已变更，请重新选择" }}
                      </option>
                      <option
                        v-for="p in choices('right')"
                        :key="p.id"
                        :value="p.id"
                        :disabled="
                          form.op !== 'divide' &&
                          !!left &&
                          left.rule.unit !== p.rule.unit
                        "
                      >
                        {{ label(p) }} · {{ p.rule.unit }}
                      </option>
                    </select></label
                  >
                </div>
              </template>
              <div class="grid">
                <label
                  >单位<input
                    v-model="form.unit"
                    :disabled="computedUnit"
                    maxlength="16"
                    placeholder="元、件、元/件"
                /></label>
                <label
                  >小数位<select
                    aria-label="小数位"
                    v-model.number="form.scale"
                  >
                    <option v-for="i in 7" :key="i" :value="i - 1">
                      {{ i - 1 }}
                    </option>
                  </select></label
                >
              </div>
              <h3>适用维度</h3>
              <div class="actions axes">
                <label v-for="d in available" :key="d" class="inline"
                  ><input
                    type="checkbox"
                    v-model="form.axes"
                    :value="d"
                    @change="!form.axes.includes(group) && (group = '')"
                  />{{ d }}</label
                >
                <span v-if="!form.axes.length">仅总计</span>
              </div>
              <small
                >只列出共同支持的维度。取消勾选后该维度不可分组或筛选。</small
              >
            </fieldset>
            <div class="period-editor">
              <div class="dsbar">
                <h3>口径有效期</h3>
                <button v-if="form.validity" @click="delete form.validity">
                  清除时间限制
                </button>
              </div>
              <small
                >北京时间 ·
                开始时刻生效，结束时刻停止供数。留空表示审批后立即生效或长期有效。</small
              >
              <div class="grid">
                <label
                  >生效时间<input
                    type="datetime-local"
                    aria-label="生效时间"
                    :value="form.validity?.start"
                    @input="setDate('start', $event)"
                /></label>
                <label
                  >失效时间<input
                    type="datetime-local"
                    aria-label="失效时间"
                    :value="form.validity?.end"
                    @input="setDate('end', $event)"
                /></label>
              </div>
              <div class="availability">
                <b>{{ periodText(form) }}</b
                ><small>{{ warning(form, at, activeFor(form.code)) }}</small>
                <small
                  v-if="
                    baseline && prior && statusAt(prior.rule, at) === '待生效'
                  "
                  >审批通过后将替换 v{{ prior.version }} 的排期。</small
                >
                <small v-if="form.validity?.end"
                  >失效后，引用此版的看板将停止重算。不会自动恢复旧版。</small
                >
                <small
                  v-for="dep in [left, right].filter((p) => p?.rule.validity)"
                  :key="dep?.id"
                  >{{ label(dep) }} · {{ dep && periodText(dep.rule) }}</small
                >
              </div>
            </div>
          </section>
          <div class="content">
            <section>
              <h2><Calculator :size="17" />试算与核对</h2>
              <div class="availability" v-if="transfer && sourcePlan">
                <strong
                  >来源 · 数据集 v{{ transfer.version }} ·
                  {{ label(sourcePlan) }}</strong
                >
                <small
                  >{{ explain(sourcePlan) }} · {{ sourcePlan.rule.unit }}</small
                >
                <small
                  >原适用维度　{{
                    sourcePlan.rule.axes.join("、") || "仅总计"
                  }}</small
                >
                <div v-if="trial?.priorTotal" class="comparison">
                  <div>
                    原快照总计<b
                      >{{ trial.priorTotal.value ?? "无有效数值" }}
                      {{ sourcePlan.rule.unit }}</b
                    >
                  </div>
                  <div>
                    本版总计<b
                      >{{ trial.report.total.value ?? "无有效数值" }}
                      {{ form.unit }}</b
                    >
                  </div>
                </div>
                <small>{{
                  trial
                    ? "请结合数据范围与公式变化判断差异。"
                    : "试算后可对照旧版总计。请检查固定条件和有效期。"
                }}</small>
              </div>
              <p v-if="frozen">
                恢复保留原版定义和依赖，可调整有效期。试算后重新提交复核。
              </p>
              <div v-if="!trial" class="expression">
                <b>{{ formula(form, left, right) }}</b>
                <small>{{
                  form.op === "percent" || form.op === "divide"
                    ? "每组与总计各自汇总后相除，分母为零时显示空值。"
                    : "在当前已发布的数据集上计算。"
                }}</small>
              </div>
              <div class="try">
                <select aria-label="试算分组" v-model="group">
                  <option value="">仅总计</option>
                  <option v-for="d in form.axes" :key="d">{{ d }}</option>
                </select>
                <button
                  class="primary"
                  :disabled="
                    !allowed(cat, 'definition:preview') ||
                    (atTime(form.op) && !form.timeField)
                  "
                  @click="run(preview)"
                >
                  试算指标
                </button>
              </div>
              <IndicatorProof
                v-if="trial"
                :plan="trial.plan"
                :report="trial.report"
              />
              <p v-else>可先保存草稿。修改输入后请重新试算。</p>
              <IndicatorImpact
                v-if="trial?.impact"
                :impact="trial.impact"
                :plan="trial.plan"
                :total="trial.report.total"
              />
            </section>
            <section>
              <h3>发布复核</h3>
              <p>
                提交后由获得此数据集授权的另一位审核人复核。已发布的上游引用保留原版本。
              </p>
              <div class="actions">
                <button v-if="revision" @click="discard">删除草稿</button>
                <button
                  v-if="!frozen"
                  :disabled="!form.code"
                  @click="run(() => save('draft'), '草稿已保存')"
                >
                  保存草稿
                </button>
                <button
                  :disabled="!trial"
                  class="primary"
                  @click="run(() => save('submit'), '指标已提交复核')"
                >
                  <Send :size="15" />提交复核
                </button>
              </div>
            </section>
          </div>
        </div>
      </template>
    </fieldset>
  </div>
</template>
<style scoped>
.time-help {
  align-self: end;
  line-height: 1.6;
}
.comparison {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(120px, 100%), 1fr));
  gap: 10px;
  font-size: 13px;
}
.comparison b {
  display: block;
  font-size: 17px;
  color: var(--green);
  margin-top: 6px;
}
.availability {
  display: grid;
  gap: 7px;
  background: var(--bg);
  border: 1px solid var(--edge);
  border-radius: 8px;
  padding: 14px 16px;
  margin: 14px 0;
  font-variant-numeric: tabular-nums;
}
.availability .dsbar span {
  color: var(--green);
  background: var(--tint);
  padding: 3px 9px;
  border-radius: 5px;
  font-size: 13px;
}
.availability .dsbar span.future {
  background: var(--panel);
  color: var(--muted);
}
.period-editor {
  border-top: 1px solid var(--edge);
  padding-top: 14px;
  margin-top: 16px;
}
.period-editor .grid {
  margin-top: 10px;
  grid-template-columns: repeat(auto-fit, minmax(min(228px, 100%), 1fr));
}
.period-editor input {
  min-width: 0;
  max-width: 100%;
}
.period-filter {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  margin: 10px 0;
}
.period-filter select {
  width: auto;
  flex: 1;
}

.indicators .row,
.actions,
.tabs,
.filters,
.types,
.try {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
}
.tabs button {
  border: 0;
  background: transparent;
}
.indicators button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
.tabs span {
  font-variant-numeric: tabular-nums;
}
.indicators .columns {
  display: grid;
  grid-template-columns: minmax(300px, 34%) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
.indicators .creation {
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 1fr);
}
.indicators .list {
  padding: 16px;
  max-height: 73vh;
}
.indicators .list button {
  display: grid;
  width: 100%;
  grid-template-columns: minmax(0, 1fr) auto;
  border: 0;
  text-align: left;
  gap: 5px;
  padding: 14px 12px;
  white-space: normal;
  overflow-wrap: anywhere;
}
.list button small {
  grid-column: 1/-1;
}
.list button span {
  font-size: 12px;
}
.filters {
  margin-bottom: 14px;
}
.filters .find {
  flex: 1;
  min-width: 120px;
}
.filters select {
  max-width: 112px;
}
.filters select,
.try select {
  margin-top: 0;
}
.try select {
  max-width: 65%;
}
.try,
.axes,
.types {
  margin: 15px 0;
}
.indicators .types button {
  display: grid;
  flex: 1;
  min-width: 100px;
  padding: 12px;
  gap: 2px;
}
.types button[aria-pressed="true"] {
  border-color: var(--green);
}
.content,
.indicators section {
  min-width: 0;
}
.content section + section {
  margin-top: 14px;
}
.facts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(130px, 1fr));
  gap: 14px;
}
.facts small,
.expression small,
.lineage small {
  display: block;
  margin: 16px 0 4px;
}
.indicators .grid {
  gap: 0 14px;
}
.indicators h3 {
  margin: 12px 0;
}
.expression {
  padding: 16px;
  border-radius: 8px;
  background: var(--tint);
  color: var(--green);
  font-variant-numeric: tabular-nums;
}
.expression small {
  margin: 6px 0 0;
}
.diff > div {
  display: grid;
  grid-template-columns: 20% 1fr 1fr;
  gap: 8px;
  padding: 10px 0;
  border-top: 1px solid var(--edge);
}
.diff del {
  color: var(--muted);
}
.indicators .empty {
  text-align: center;
  padding: 54px 14px;
}
.empty h2 {
  justify-content: center;
  margin: 16px;
}
@media (max-width: 1080px) {
  .indicators .columns {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
  }
  .indicators .list {
    max-height: 290px;
    margin-bottom: 0;
  }
  .indicators .grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
