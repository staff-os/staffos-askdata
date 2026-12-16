<script setup lang="ts">
import ConfirmationDialog from "./ConfirmationDialog.vue";
import {
  ref,
  computed,
  onMounted,
  defineAsyncComponent,
  watch,
  nextTick,
} from "vue";
import {
  MessagesSquare,
  Layers3,
  LayoutDashboard,
  Database,
  BookOpen,
  Calculator,
  ShieldCheck,
  ScrollText,
  PanelLeftClose,
  PanelLeftOpen,
  ChartNoAxesCombined,
  ChevronDown,
} from "lucide-vue-next";
import {
  api,
  catalog as cat,
  run,
  error,
  notice,
  busy,
  opening,
  bridge,
  allowed,
  type Catalog,
} from "./api";
import Sources from "./Sources.vue";
import { canModel, type Launch } from "./datasets";
const DatasetCenter = defineAsyncComponent(() => import("./DatasetCenter.vue"));
import type { Seed } from "./canvas";
const DatasetBoards = defineAsyncComponent(() => import("./DatasetBoards.vue"));
const canvasView = ref<InstanceType<typeof DatasetBoards>>();
const boardSeed = ref<Seed>();
const resumeId = ref<string>();
const DatasetAsk = defineAsyncComponent(() => import("./DatasetAsk.vue"));
const Query = defineAsyncComponent(() => import("./Query.vue"));
const SemanticCenter = defineAsyncComponent(
  () => import("./SemanticCenter.vue"),
);
const VocabularyCenter = defineAsyncComponent(
  () => import("./VocabularyCenter.vue"),
);
const DatasetMetrics = defineAsyncComponent(
  () => import("./DatasetMetrics.vue"),
);
const MetricCenter = defineAsyncComponent(() => import("./MetricCenter.vue"));
const DatasetAccess = defineAsyncComponent(
  () => import("./governance/DatasetAccess.vue"),
);
const accessView = ref<InstanceType<typeof DatasetAccess>>();
const owned = computed(() => cat.value?.datasets?.filter((d) => d.owner) || []);
const Governance = defineAsyncComponent(() => import("./Governance.vue"));
const menu = [
  ["智能问数", "query:run", MessagesSquare, "分析", "ask"],
  ["BI 看板", "board:read", LayoutDashboard, "分析", "boards"],
  ["数据连接", "source:read", Database, "数据管理", "sources"],
  ["数据集", "source:validate", Layers3, "数据管理", "datasets"],
  ["业务语义", "definition:read", BookOpen, "数据管理", "terms"],
  ["指标管理", "definition:read", Calculator, "数据管理", "definitions"],
  ["数据权限", "access:read", ShieldCheck, "治理", "policies"],
  ["审计记录", "audit:read", ScrollText, "治理", "audit"],
] as const;
const tab = ref("智能问数"),
  compact = ref(false),
  mobile = ref(false);
const nav = computed(() =>
  menu.filter(
    (m) =>
      cat.value &&
      allowed(cat.value, m[1]) &&
      (m[0] !== "数据集" || canModel(cat.value)),
  ),
);
const queryView = ref<InstanceType<typeof Query>>();
const governanceView = ref<InstanceType<typeof Governance>>();
const metricView = ref<InstanceType<typeof MetricCenter>>();
const indicatorView = ref<InstanceType<typeof DatasetMetrics>>();
const initialMetric = ref("");
const vocabularyView = ref<InstanceType<typeof VocabularyCenter>>();
const termView = ref<InstanceType<typeof SemanticCenter>>();
const sourceView = ref<InstanceType<typeof Sources>>();
const modelView = ref<InstanceType<typeof DatasetCenter>>();
const launch = ref<Launch>();
const chosen = ref("");
const choice = computed(() =>
  cat.value?.datasets?.find((c) => c.id === chosen.value),
);
function startDataset(v: Launch) {
  return go("数据集", () => {
    launch.value = v;
  });
}
function startTerms(id: string) {
  return go("业务语义", () => {
    chosen.value = id;
  });
}
function grant(id: string) {
  return go("数据权限", () => {
    chosen.value = id;
  });
}
function openMetrics(id: string) {
  return go("指标管理", () => {
    chosen.value = id;
  });
}
function startAsk(id: string, metric = "", turn?: string) {
  return go("智能问数", () => {
    chosen.value = id;
    initialMetric.value = metric;
    resumeId.value = turn;
  });
}
function startBoard(seed: Seed) {
  const id = chosen.value;
  return go("BI 看板", () => {
    chosen.value = id;
    boardSeed.value = seed;
  });
}
function fromBoard(turn?: string) {
  return startAsk(chosen.value, "", turn);
}
async function mayNavigate() {
  const screens = [
    modelView,
    indicatorView,
    vocabularyView,
    accessView,
    governanceView,
    canvasView,
    queryView,
    sourceView,
    termView,
    metricView,
  ];
  for (const screen of screens) {
    const current = screen.value;
    if (current && (!(await current.canLeave()) || current !== screen.value))
      return false;
  }
  return true;
}
async function selectDataset(e: Event) {
  const el = e.target as HTMLSelectElement;
  const target = el.value;
  el.value = chosen.value;
  if (target === chosen.value || !(await mayNavigate())) return;
  initialMetric.value = "";
  boardSeed.value = undefined;
  resumeId.value = undefined;
  chosen.value = target;
  error.value = "";
  notice.value = "";
}
async function refresh() {
  cat.value = await api<Catalog>("catalog");
}
const destination = ref("");
function navigate(label: string) {
  mobile.value = false;
  if (busy.value && opening.value) {
    destination.value = label === tab.value ? "" : label;
    return;
  }
  if (!busy.value) void go(label);
}
// 等组件渲染完再复用离开确认。身份失效或上下文变化时取消旧选择。
watch(
  [busy, cat, tab],
  ([working, session, current], [, previous, origin]) => {
    if (!session || session !== previous || current !== origin)
      destination.value = "";
    if (working || !destination.value) return;
    const next = destination.value;
    destination.value = "";
    void go(next);
  },
  { flush: "post" },
);
async function go(v: string, onEnter?: () => void) {
  if (!nav.value.some((m) => m[0] === v)) return;
  mobile.value = false;
  if (tab.value !== v && !(await mayNavigate())) return;
  if (tab.value !== v) {
    boardSeed.value = undefined;
    resumeId.value = undefined;
    launch.value = undefined;
    initialMetric.value = "";
    chosen.value =
      (v === "智能问数" ||
        v === "BI 看板" ||
        v === "业务语义" ||
        v === "指标管理") &&
      !cat.value?.active
        ? cat.value?.datasets?.[0]?.id || ""
        : "";
  }
  // 与页面切换同步传入目标，确保组件首次挂载时就能读取编辑上下文。
  tab.value = v;
  onEnter?.();
  error.value = "";
  notice.value = "";
  const item = nav.value.find((m) => m[0] === v);
  history.replaceState(null, "", "#" + item?.[4]);
  bridge.notifyRouteChange("/", v);
  window.scrollTo(0, 0);
}
async function initialize(deepLink = false) {
  let first: Catalog | undefined;
  await run(async () => {
    first = await api<Catalog>("catalog");
  });
  if (!first) return;
  cat.value = first;
  const link =
    deepLink && nav.value.find((m) => m[4] === location.hash.slice(1));
  if (!first.active && first.datasets?.length && allowed(first, "query:run"))
    chosen.value = first.datasets[0].id;
  if (link) go(link[0]);
  else if (!first.active && !chosen.value && allowed(first, "source:read"))
    go("数据连接");
  else if (nav.value[0]) go(nav.value[0][0]);
}
watch(error, async (message) => {
  if (message) {
    await nextTick();
    document
      .querySelector("[role=alert]")
      ?.scrollIntoView({ block: "nearest" });
  }
});
onMounted(() => initialize(true));
</script>
<template>
  <div class="shell" :class="{ compact, expanded: mobile }">
    <header v-if="cat" class="rail">
      <div class="identity">
        <span><ChartNoAxesCombined :size="19" /></span><b>智能问数</b>
        <button
          class="fold"
          :aria-label="compact ? '展开导航' : '收起导航'"
          @click="compact = !compact"
        >
          <component
            :is="compact ? PanelLeftOpen : PanelLeftClose"
            :size="17"
          />
        </button>
        <button
          class="mobile"
          :aria-expanded="mobile"
          @click="mobile = !mobile"
        >
          {{ tab }} <ChevronDown :size="16" />
        </button>
      </div>
      <nav aria-label="问数导航">
        <template v-for="([label, , icon, group], i) in nav" :key="label">
          <div v-if="group !== nav[i - 1]?.[3]" class="navgroup">
            {{ group }}
          </div>
          <button
            :title="label"
            :aria-label="label"
            :aria-current="tab === label ? 'page' : undefined"
            :disabled="busy && !opening"
            :class="{ waiting: destination === label }"
            @click="navigate(label)"
          >
            <component :is="icon" :size="18" /><span>{{ label }}</span>
          </button>
        </template>
      </nav>
      <div class="railfoot" v-if="tab !== '数据连接' || !cat.active">
        <small v-if="tab === '智能问数' && choice"
          >{{ choice.name }} · v{{ choice.version }}</small
        ><small v-else-if="cat.datasets?.length && !cat.active"
          >可问数据集 {{ cat.datasets.length }} 个</small
        ><small v-else>{{ cat.active?.batch || "尚未发布数据" }}</small>
      </div>
    </header>
    <main
      :class="{
        workspace: [
          '数据连接',
          '数据集',
          '业务语义',
          '指标管理',
          'BI 看板',
        ].includes(tab),
      }"
    >
      <div v-if="busy" class="progress" :class="{ scheduled: destination }">
        <span role="status" aria-atomic="true">
          {{ opening ? "正在加载" + tab : "正在处理…" }}
          <strong v-if="destination">加载后切换到{{ destination }}</strong>
        </span>
        <button v-if="destination" @click="destination = ''">取消切换</button>
      </div>
      <div v-if="error" role="alert">{{ error }}</div>
      <div v-if="notice" role="status" class="success">{{ notice }}</div>
      <template v-if="cat">
        <Sources
          v-if="tab === '数据连接'"
          ref="sourceView"
          :cat="cat"
          :refresh="refresh"
          @dataset="startDataset"
          @ask="go('智能问数')"
        />
        <DatasetCenter
          v-else-if="tab === '数据集'"
          ref="modelView"
          :cat="cat"
          :refresh="refresh"
          :launch="launch"
          @sources="go('数据连接')"
          @ask="startAsk"
          @terms="startTerms"
          @metrics="openMetrics"
          @grant="grant"
        />
        <template v-else-if="['智能问数', 'BI 看板'].includes(tab)">
          <label v-if="cat.datasets?.length" class="ds-choice"
            >{{ tab === "BI 看板" ? "看板数据集" : "问数数据集"
            }}<select :disabled="busy" :value="chosen" @change="selectDataset">
              <option value="">销售流水</option>
              <option v-for="d in cat.datasets" :key="d.id" :value="d.id">
                {{ d.name }} · v{{ d.version }}
              </option>
            </select></label
          >
          <DatasetAsk
            v-if="tab === '智能问数' && choice"
            :key="
              choice.id +
              ':' +
              choice.version +
              ':' +
              choice.vocabulary.id +
              ':' +
              choice.indicators.id +
              ':' +
              choice.scope
            "
            :initial-metric="initialMetric"
            :resume-id="resumeId"
            @board="startBoard"
            @consumed="resumeId = undefined"
            :dataset="choice"
            @refresh="run(refresh)"
          />
          <DatasetBoards
            v-else-if="choice"
            ref="canvasView"
            :key="
              JSON.stringify([
                choice.id,
                choice.version,
                choice.scope,
                choice.vocabulary.id,
                choice.indicators.id,
              ])
            "
            :dataset="choice"
            :seed="boardSeed"
            @ask="fromBoard"
            @consumed="boardSeed = undefined"
          />
          <Query
            v-else
            ref="queryView"
            @start="go('智能问数')"
            :key="tab"
            :cat="cat"
            :board="tab === 'BI 看板'"
          />
        </template>
        <template v-else-if="tab === '业务语义'">
          <label v-if="cat.datasets?.length" class="ds-choice"
            >语义范围<select
              :disabled="busy"
              :value="chosen"
              @change="selectDataset"
            >
              <option value="">销售流水</option>
              <option v-for="d in cat.datasets" :key="d.id" :value="d.id">
                {{ d.name }} · v{{ d.version }}
              </option>
            </select></label
          >
          <VocabularyCenter
            v-if="choice"
            :key="choice.id + ':' + choice.version"
            ref="vocabularyView"
            :dataset="choice"
            :cat="cat"
            :refresh="refresh"
            @ask="startAsk"
          />
          <SemanticCenter v-else ref="termView" :cat="cat" :refresh="refresh" />
        </template>
        <template v-else-if="tab === '指标管理'">
          <label v-if="cat.datasets?.length" class="ds-choice"
            >指标范围<select
              :disabled="busy"
              :value="chosen"
              @change="selectDataset"
            >
              <option value="">销售流水</option>
              <option v-for="d in cat.datasets" :key="d.id" :value="d.id">
                {{ d.name }} · v{{ d.version }}
              </option>
            </select></label
          >
          <DatasetMetrics
            v-if="choice"
            :key="choice.id + ':' + choice.version"
            ref="indicatorView"
            :cat="cat"
            :dataset="choice"
            :refresh="refresh"
            @ask="startAsk"
          />
          <MetricCenter v-else ref="metricView" :cat="cat" :refresh="refresh" />
        </template>
        <template v-else>
          <label v-if="tab === '数据权限' && owned.length" class="ds-choice"
            >授权范围<select
              aria-label="授权范围"
              :disabled="busy"
              :value="chosen"
              @change="selectDataset"
            >
              <option value="">销售流水与全局授权</option>
              <option v-for="d in owned" :key="d.id" :value="d.id">
                {{ d.name }} · v{{ d.version }}
              </option>
            </select></label
          >
          <DatasetAccess
            v-if="tab === '数据权限' && choice?.owner"
            :key="choice.id + ':' + choice.version"
            ref="accessView"
            :dataset="choice"
            :cat="cat"
            :refresh="refresh"
          />
          <Governance
            ref="governanceView"
            v-else
            :key="tab"
            :tab="tab"
            :cat="cat"
            :refresh="refresh"
          />
        </template>
      </template>
      <button v-else-if="error" @click="initialize()">重试</button>
    </main>
    <ConfirmationDialog v-if="cat" />
  </div>
</template>
<style scoped>
.ds-choice {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 0 20px;
}
.ds-choice select {
  width: min(54vw, 320px);
}
.shell {
  display: flex;
  align-items: flex-start;
  min-height: 100dvh;
  --green: #2457cb;
  --accent: #2b5de5;
  --tint: #edf3ff;
  --edge: #dfe5ee;
  --bg: #f5f7fb;
  --ink: #18283e;
  --muted: #566780;
  background: var(--bg);
  color: var(--ink);
}
:global(:root[data-theme="dark"] .shell) {
  --green: #9abaff;
  --accent: #315bce;
  --tint: #1d3557;
  --edge: #34445b;
  --bg: #101926;
  --ink: #edf3ff;
  --muted: #a1b4cb;
}
.shell main {
  min-width: 0;
  flex: 1;
  margin: 0 auto;
  padding: 28px clamp(20px, 2.55vw, 48px) 48px;
  max-width: 1500px;
}
.shell main.workspace {
  max-width: 1840px;
}
.rail {
  position: sticky;
  top: 0;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  flex-wrap: nowrap;
  justify-content: flex-start;
  gap: 0;
  height: 100dvh;
  overflow: auto;
  width: 204px;
  padding: 0 13px;
  flex: none;
  background: var(--panel);
  border-right: 1px solid var(--edge);
}
.rail nav {
  display: block;
  flex-shrink: 0;
}
.identity,
.rail button {
  display: flex;
  align-items: center;
  gap: 11px;
}
.identity {
  min-height: 73px;
  padding: 0 6px;
  border-bottom: 1px solid var(--edge);
  font-size: 16px;
}
.identity > span {
  display: grid;
  place-items: center;
  border-radius: 8px;
  background: var(--accent);
  color: white;
  width: 30px;
  height: 30px;
}
.rail button {
  border: 0;
  color: var(--muted);
  padding: 10px 13px;
  text-align: left;
  width: 100%;
  border-radius: 6px;
}
.rail button:hover,
.rail button[aria-current] {
  color: var(--green);
  background: var(--tint);
}
.rail button[aria-current] {
  font-weight: 600;
}
.rail button.waiting {
  box-shadow: inset 0 0 0 1px var(--green);
  color: var(--green);
}
.scheduled {
  display: flex;
  align-items: center;
  gap: 18px;
  max-width: calc(100vw - 32px);
  margin: 0;
  background: var(--panel);
  border: 1px solid var(--edge);
  box-shadow: 0 8px 26px #192f4020;
  color: var(--muted);
  font-size: 12px;
}
.scheduled strong {
  color: var(--ink);
  font-size: 14px;
}
.scheduled button {
  flex: none;
  font-size: 13px;
  color: var(--green);
}
.rail .identity button {
  margin-left: auto;
  width: auto;
  padding: 6px;
}
.rail .identity .mobile {
  display: none;
}
.navgroup {
  font-size: 12px;
  color: var(--muted);
  margin: 24px 13px 9px;
}
.rail button + button {
  margin-top: 3px;
}
.railfoot {
  margin-top: auto;
  border-top: 1px solid var(--edge);
  padding: 16px 7px;
}
@media (min-width: 761px) {
  .compact .rail {
    width: 70px;
  }
  .compact .identity b,
  .compact .identity span,
  .compact .rail button span,
  .compact .navgroup,
  .compact .railfoot {
    display: none;
  }
  .compact .rail nav {
    margin-top: 14px;
  }
}
@media (max-width: 760px) {
  .shell {
    display: block;
  }
  .rail {
    position: relative;
    background: var(--panel);
    height: auto;
    width: 100%;
    border: 0;
    border-bottom: 1px solid var(--edge);
  }
  .identity {
    min-height: 53px;
    border: 0;
  }
  .rail .identity .mobile {
    display: flex;
    font-size: 14px;
  }
  .rail .identity .fold,
  .railfoot,
  .rail nav,
  .navgroup {
    display: none;
  }
  .expanded .rail nav {
    display: grid;
    grid-template-columns: 1fr 1fr;
    padding-bottom: 10px;
  }
  .shell main {
    padding: 18px 14px 28px;
  }
}
</style>
