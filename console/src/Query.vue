<script setup lang="ts">
import { askDiscard, afterLeave } from "./leave";
import { reactive, ref, onMounted, onBeforeUnmount, computed } from "vue";
import { api, run, loadPage, busy, type Catalog, allowed } from "./api";
import { money, growth, amount } from "./format";
import { executionName, type Result } from "./result";
import RecentSales from "./RecentSales.vue";
import { summary, type RecentStep } from "./salesHistory";
import QuestionBox from "./QuestionBox.vue";
import QueryCriteria from "./QueryCriteria.vue";
import ResultPlot from "./ResultPlot.vue";
import ResultBasis from "./ResultBasis.vue";
import BoardIndex from "./BoardIndex.vue";
import BoardToolbar from "./BoardToolbar.vue";
import { LinkHistory, type Link, representatives, type Board } from "./boards";
import { PanelLeft, LayoutDashboard, Undo2 } from "lucide-vue-next";
const emit = defineEmits<{ start: [] }>();
const directory = ref<InstanceType<typeof BoardIndex>>();
const narrow = window.matchMedia("(max-width:980px)");
const showIndex = ref(!narrow.matches);
const resizeIndex = () => {
  showIndex.value = !narrow.matches;
};
onMounted(() => narrow.addEventListener("change", resizeIndex));
onBeforeUnmount(() => narrow.removeEventListener("change", resizeIndex));
const props = defineProps<{ cat: Catalog; board: boolean }>();
const layout = ref("chartFirst"),
  mode = ref("auto"),
  resumed = ref(false);
const q = ref(""),
  result = ref<Result>(),
  history = ref<{ q: string; id: string; recent?: string }[]>([]),
  title = ref("区域销售对比"),
  shared = ref(false);
const choices = ref<string[]>([]),
  clarify = ref(""),
  chart = ref("bar");
const boards = ref<Board[]>([]),
  current = ref<Board>(),
  path = reactive(new LinkHistory()),
  region = computed(() => path.current.region),
  channel = computed(() => path.current.channel);
type Tile = {
  parent?: string;
  board?: string;
  index?: number;
  chart: string;
  layout: string;
  name: string;
};
const draft = ref<Tile[]>([]),
  base = ref("");
const composing = computed(() => !!base.value || draft.value.length > 0);
function discard() {
  draft.value = [];
  base.value = "";
  shared.value = false;
  title.value = "区域销售对比";
}
function add() {
  const v = result.value;
  if (!v?.id || draft.value.length >= 8) return;
  draft.value.push({
    parent: v.id,
    chart: chart.value,
    layout: layout.value,
    name: [v.definition[0], v.plan.region, v.plan.channel]
      .filter(Boolean)
      .join(" · "),
  });
  reset();
}
function edit() {
  const b = current.value,
    v = result.value;
  if (!b || !v) return;
  base.value = b.id;
  title.value = b.title;
  shared.value = false;
  draft.value = (v.widgets || [v]).map((item, index) => ({
    board: b.id,
    index,
    chart: item.chart || b.chart,
    layout: item.layout || b.layout,
    name: item.definition[0],
  }));
}
function move(i: number, delta: number) {
  const [tile] = draft.value.splice(i, 1);
  draft.value.splice(i + delta, 0, tile);
}
async function save() {
  const next = await api<Board>("boards", {
    title: title.value,
    shared: shared.value,
    baseId: base.value || undefined,
    widgets: draft.value.map(({ parent, board, index, chart, layout }) => ({
      parent,
      board,
      index,
      chart,
      layout,
    })),
  });
  discard();
  if (props.board) {
    boards.value = await api("boards");
    const b = boards.value.find((x) => x.id === next.id);
    directory.value?.reset();
    if (b) await render(b);
  }
}
async function withdraw() {
  await api("boards", { withdraw: current.value?.id });
  boards.value = await api("boards");
  current.value = boards.value.find((b) => b.id === current.value?.id);
}
function canLeave() {
  return (
    !composing.value ||
    askDiscard(
      "看板修改",
      "离开后，本次编辑的看板内容将丢失。已保存的版本不受影响。",
    )
  );
}
defineExpose({ canLeave });
async function choose(b: Board) {
  if (!(await canLeave())) return;
  if (narrow.matches) showIndex.value = false;
  run(() => render(b));
}
async function reload() {
  const old = current.value?.id;
  reset();
  discard();
  current.value = undefined;
  boards.value = await api<Board[]>("boards");
  const b =
    boards.value.find((x) => x.id === old) ||
    representatives(boards.value, "all", "")[0];
  if (b) await render(b);
}
function filter(area: string, ch: string) {
  if (!current.value || composing.value) return;
  run(() => {
    path.apply(area, ch);
    return render(current.value!, true);
  });
}
function moveFilter(by: 1 | -1) {
  if (!current.value || composing.value) return;
  run(async () => {
    if (path.move(by)) await render(current.value!, true);
  });
}
function link(item: Link) {
  filter(item.region ?? region.value, item.channel ?? channel.value);
}
onMounted(() => {
  if (props.board) loadPage(reload);
});
function ask(
  text: string,
  adjustment?: { field: string; value?: string },
  step?: number,
) {
  if (!text.trim()) return;
  run(async () => {
    result.value = undefined;
    choices.value = [];
    clarify.value = "";
    const v = await api<Result>("ask", {
      text,
      mode: adjustment ? "rule" : mode.value,
      adjustment,
      parent: history.value.at(step ?? -1)?.id || null,
    });
    if (v.status === "clarify") {
      clarify.value =
        (v.message || "") +
        (["timeout", "offline", "unavailable", "invalid"].includes(
          v.modelStatus || "",
        )
          ? " 模型未返回可执行计划，可切换规则解析。"
          : "");
      choices.value = v.choices || [];
      return;
    }
    result.value = v;
    if (step != null) history.value = history.value.slice(0, step);
    history.value.push({ q: text, id: v.id! });
    if (!adjustment) q.value = "";
  });
}
function reset() {
  result.value = undefined;
  history.value = [];
  clarify.value = "";
  choices.value = [];
  q.value = "";
}
async function render(b: Board, keep = false) {
  result.value = undefined;
  reset();
  discard();
  current.value = b;
  if (!keep) path.reset();
  chart.value = b.chart;
  layout.value = b.layout;
  resumed.value = false;
  result.value = await api<Result>("boards/render", {
    id: b.id,
    region: region.value || null,
    channel: channel.value || null,
  });
}
async function resume(index = 0, linked = false) {
  if (!current.value) return;
  const b = current.value;
  result.value = undefined;
  const v = await api<Result>("boards/render", {
    id: b.id,
    resume: true,
    region: linked && region.value ? region.value : null,
    channel: linked && channel.value ? channel.value : null,
    index,
  });

  chart.value = v.chart || b.chart;
  layout.value = v.layout || b.layout;
  result.value = v;
  history.value = [{ id: v.id!, q: b.title }];
  resumed.value = true;
}
async function review(approve: boolean) {
  await api("boards/review", { id: current.value?.id, approve });
  await reload();
}
const axes = computed(() =>
  ["region", "channel"].filter((key) =>
    (result.value?.widgets || [result.value]).every((v) =>
      v?.dimensions?.includes(key),
    ),
  ),
);
function drill(label: string) {
  const target = result.value?.drillGroup;
  if (!target || !result.value?.id || busy.value) return;
  const title = { region: "按区域", channel: "按渠道", total: "合计" }[target];
  ask(label + " · " + title, { field: "drill", value: label });
}
function restore(id: string, keepDraft = false) {
  void run(async () => {
    const draftText = q.value;
    reset();
    if (keepDraft) q.value = draftText;
    const answer = await api<Result & { trail: RecentStep[] }>(
      "ask?recent=resume",
      { parent: id },
    );
    history.value = answer.trail.map((step, i) => ({
      id: i === answer.trail.length - 1 ? answer.id! : step.id,
      recent: step.id,
      q: summary(step),
    }));
    result.value = answer;
  });
}
function back(i: number) {
  const step = history.value[i];
  if (step.recent) restore(step.recent, true);
  else ask(step.q, { field: "replay" }, i);
}
</script>
<template>
  <div class="title" :class="{ 'bd-header': board }">
    <div>
      <h1>{{ board ? "BI 看板" : "智能问数" }}</h1>
      <p>
        {{
          board
            ? "按保存时的批次和口径重新核验当前权限。"
            : "最近完整周与前一周对比 · " + cat.regions.join("、")
        }}
      </p>
    </div>
    <button
      v-if="board && !resumed"
      class="toggle"
      :aria-expanded="showIndex"
      @click="showIndex = !showIndex"
    >
      <PanelLeft :size="16" />{{ showIndex ? "收起目录" : "展开目录" }}
    </button>
    <div v-if="!board" class="row">
      <RecentSales :has-draft="!!q.trim()" @resume="restore" />
      <button :disabled="busy" @click="reset">＋ 新问题</button>
    </div>
  </div>
  <QuestionBox
    v-if="!board || resumed"
    v-model="q"
    v-model:mode="mode"
    :steps="history"
    :cat="cat"
    :result="result"
    :resumed="resumed"
    :choices="choices"
    :clarify="clarify"
    @ask="ask"
    @back="back"
    @leave="run(() => render(current!, true))"
  />
  <div :class="{ 'bd-work': board && !resumed && showIndex }">
    <BoardIndex
      v-if="board && !resumed"
      v-show="showIndex"
      ref="directory"
      :boards="boards"
      :current="current"
      :review="allowed(cat, 'board:review')"
      @choose="choose"
      @refresh="afterLeave(canLeave(), () => run(reload))"
      @start="emit('start')"
    />
    <div :class="{ 'bd-canvas': board && !resumed }">
      <template v-if="board && !resumed">
        <BoardToolbar
          v-if="current"
          :current="current"
          :boards="boards"
          :editing="composing"
          :result="result"
          :cat="cat"
          :region="region"
          :channel="channel"
          @choose="choose"
          @filter="filter"
          @edit="edit"
          :channel-first="path.current.channelFirst"
          :undo="path.canUndo"
          :redo="path.canRedo"
          @move="moveFilter"
          @resume="(linked) => run(() => resume(0, linked))"
          @withdraw="run(withdraw, '共享已撤回')"
          @review="(ok) => run(() => review(ok), ok ? '已批准共享' : '已退回')"
        />
        <section class="bd-empty" v-else-if="!busy">
          <LayoutDashboard :size="30" />
          <h2>{{ boards.length ? "请选择看板" : "暂无可见看板" }}</h2>
          <p>从智能问数保存结果，或请作者申请共享。</p>
          <button class="primary" @click="emit('start')">去问数</button>
        </section>
      </template>
      <section v-if="composing">
        <h2>{{ base ? "编辑新版本" : "组合看板" }} · {{ draft.length }} / 8</h2>
        <p>
          {{
            base
              ? "旧版本保持不变，新版本共享需要重新审批。"
              : "继续问数并加入组件。请在首次查询后 15 分钟内保存同一批次的结果。"
          }}
        </p>
        <div
          class="row"
          v-for="(tile, i) in draft"
          :key="tile.parent || tile.index"
        >
          <strong>{{ i + 1 }} · {{ tile.name }}</strong>
          <select v-model="tile.chart" :aria-label="'图形 ' + (i + 1)">
            <option value="bar">柱状图</option>
            <option value="line">折线图</option>
            <option value="table">表格</option>
            <option value="card">指标卡</option>
          </select>
          <select
            v-if="['bar', 'line'].includes(tile.chart)"
            v-model="tile.layout"
            :aria-label="'布局 ' + (i + 1)"
          >
            <option value="chartFirst">先图后表</option>
            <option value="tableFirst">先表后图</option>
            <option value="side">图表并排</option>
          </select>
          <button :disabled="i === 0" @click="move(i, -1)">上移</button>
          <button :disabled="i === draft.length - 1" @click="move(i, 1)">
            下移
          </button>
          <button @click="draft.splice(i, 1)">移除</button>
        </div>
        <div class="row">
          <input v-model="title" maxlength="50" aria-label="组合看板名称" />
          <label class="inline" v-if="allowed(cat, 'source:publish')"
            ><input v-model="shared" type="checkbox" />申请共享</label
          >
          <button
            class="primary"
            :disabled="busy || !draft.length || !title.trim()"
            @click="
              run(
                save,
                shared ? '看板已保存，待其他管理员复核共享' : '组合看板已保存',
              )
            "
          >
            保存组合看板
          </button>
          <button @click="discard">取消组合</button>
        </div>
      </section>
      <div class="combined" v-if="board && !resumed && result?.widgets">
        <section
          v-for="(panel, i) in result.widgets"
          :key="i"
          data-testid="panel"
        >
          <div class="title">
            <h2>{{ panel.definition[0] }}</h2>
            <button
              :disabled="busy || composing"
              @click="run(() => resume(i, true))"
            >
              继续追问
            </button>
          </div>
          <strong class="number" data-testid="total">{{
            panel.unit === "分" && panel.total.current != null
              ? amount(panel.total.current)
              : money(panel.total.current, panel.unit)
          }}</strong>
          <p>
            环比 {{ growth(panel.total.growth) }} ·
            {{ panel.plan.region || "授权区域" }} ·
            {{ panel.plan.channel || "授权渠道" }}
          </p>
          <p v-if="panel.status === 'empty'">当前筛选范围没有流水</p>
          <p v-if="panel.plan.group === 'month'">仅按月拆分已入库的两周流水</p>
          <ResultBasis :result="panel" :cat="cat" />
          <ResultPlot
            :result="panel"
            :chart="panel.chart || 'bar'"
            :layout="panel.layout || 'chartFirst'"
            :interactive="!composing"
            :axes="axes"
            @link="link"
          />
        </section>
      </div>
      <section v-else-if="result" class="answer">
        <QueryCriteria
          v-if="result.id && (!board || resumed)"
          :result="result"
          :regions="cat.regions"
          @adjust="ask"
        />
        <div class="answer-scope" v-if="result.parser">
          <span
            >{{ executionName(result.parser) }} ·
            {{ result.plan.region || "授权区域"
            }}<template v-if="result.dimensions?.includes('channel')">
              · {{ result.plan.channel || "全部可用渠道" }}</template
            ></span
          >
          <button
            v-if="history.length > 1"
            :disabled="busy"
            @click="back(history.length - 2)"
          >
            <Undo2 :size="14" />返回上一步
          </button>
        </div>
        <p v-if="result.plan.group === 'month'">
          按自然月拆分已入库的两周流水，非整月业绩。前期从 {{ result.start }} 到
          {{ result.middle }}，本期从 {{ result.middle }} 到
          {{ result.end }}，结束日期不含当天。
        </p>
        <div class="title">
          <div>
            <h2>
              {{ result.definition[0] }}
              <small
                >本期 {{ result.middle }} 至 {{ result.end }}（不含）</small
              >
            </h2>
            <strong class="number" data-testid="total">{{
              result.unit === "分" && result.total.current != null
                ? amount(result.total.current)
                : money(result.total.current, result.unit)
            }}</strong>
            <p>
              环比 {{ growth(result.total.growth) }} · 前期
              {{ money(result.total.previous, result.unit) }} ·
              {{ result.definition[1] }}
            </p>
          </div>
          <label v-if="['bar', 'line'].includes(chart)"
            >组件布局<select v-model="layout">
              <option value="chartFirst">先图后表</option>
              <option value="tableFirst">先表后图</option>
              <option value="side">图表并排</option>
            </select></label
          >
          <label
            >展示方式<select v-model="chart">
              <option value="bar">柱状图</option>
              <option value="line">折线图</option>
              <option value="table">表格</option>
              <option value="card">指标卡</option>
            </select></label
          >
        </div>
        <ResultBasis :key="result.id" :result="result" :cat="cat" />
        <ResultPlot
          :result="result"
          :chart="chart"
          :layout="layout"
          :interactive="board && !resumed && !composing"
          :explore="(!board || resumed) && !!result.id"
          :axes="axes"
          @link="link"
          @drill="drill"
        />
        <p v-if="result.status === 'empty'" role="status">
          当前筛选范围没有流水，可尝试放宽条件。
        </p>
        <div v-if="!board && allowed(cat, 'board:edit')" class="row">
          <button @click="add" :disabled="draft.length >= 8 || busy">
            加入组合
          </button>
          <template v-if="!composing"
            ><input
              v-model="title"
              maxlength="50"
              aria-label="看板名称"
            /><label v-if="allowed(cat, 'source:publish')" class="inline"
              ><input v-model="shared" type="checkbox" />租户内共享</label
            ><button
              @click="
                run(
                  () =>
                    api('boards', {
                      parent: result?.id,
                      title,
                      chart,
                      shared,
                      layout,
                    }),
                  shared ? '看板已保存，待其他管理员复核共享' : '看板已保存',
                )
              "
            >
              保存到看板
            </button></template
          >
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.answer-scope {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  justify-content: space-between;
  margin: 0 0 12px;
  color: var(--muted);
}
.answer-scope button {
  display: flex;
  gap: 5px;
  align-items: center;
  color: var(--green);
  padding: 6px 10px;
  font-size: 13px;
}

section {
  container-type: inline-size;
}
.answer h2 {
  margin-bottom: 4px;
}
.answer .title {
  justify-content: flex-start;
}
.answer .title > div {
  margin-right: auto;
}
.answer label {
  font-size: 13px;
}
.bd-header {
  margin-bottom: 12px;
}
.toggle {
  display: flex;
  align-items: center;
  gap: 8px;
}
.bd-work {
  display: grid;
  grid-template-columns: 236px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.bd-canvas {
  min-width: 0;
}
.bd-empty {
  text-align: center;
  margin-top: 0;
  padding: 64px 16px;
}
.bd-empty svg {
  color: var(--green);
  margin-bottom: 12px;
}
.bd-canvas .title h2 {
  margin-bottom: 0;
}
.combined .title {
  margin-bottom: 12px;
}
.combined .title button {
  padding: 6px 10px;
  font-size: 13px;
}
.combined section {
  padding: 18px;
}
@media (max-width: 980px) {
  .bd-work {
    grid-template-columns: 1fr;
  }
}
.combined {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(390px, 100%), 1fr));
  gap: 16px;
}
.combined section {
  min-width: 0;
  margin: 0;
}
</style>
