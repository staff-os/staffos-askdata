<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { askDiscard } from "./leave";
import { ref, computed, watch, onMounted, onUnmounted, nextTick } from "vue";
import {
  LayoutDashboard,
  Search,
  Plus,
  RefreshCw,
  ArrowLeft,
  ChevronRight,
  ChevronLeft,
  SquarePen,
  Check,
  ArrowRight,
  X,
  Layers3,
} from "lucide-vue-next";
import {
  catalog,
  allowed,
  busy,
  api,
  run,
  loadPage,
  error,
  type Catalog,
} from "./api";
import { time } from "./sources/model";
import type { Choice } from "./datasets";
import { signature } from "./governance/scopes";
import {
  tile,
  selection,
  cascade,
  type CascadeMode,
  type Guide,
  change,
  sameValues,
  withPeriod,
  filters,
  payload,
  shelf,
  start,
  type Entry,
  type Seed,
  type Draft,
  type Output,
} from "./canvas";
import { valuesOf, type Turn, type Filter } from "./dialogue";
import CanvasEditor from "./CanvasEditor.vue";
import BoardRenewal from "./BoardRenewal.vue";
import BoardVersions from "./BoardVersions.vue";
import BoardFilters from "./BoardFilters.vue";
import BoardViews from "./BoardViews.vue";
import type { Shelf, EditView, PersonalView } from "./boardViews";
import { returnTo } from "./drill";
import BoardWidget from "./BoardWidget.vue";
import "./dataset.css";
const confirmAction = useConfirmation();
const props = defineProps<{ dataset: Choice; seed?: Seed }>();
const emit = defineEmits<{ ask: [turn?: string]; consumed: [] }>();
const data = props.dataset;
const pick = selection(data);
const suffix = "?dataset=" + encodeURIComponent(data.id);
const editor = computed(
  () => !!catalog.value && allowed(catalog.value, "board:edit"),
);
const publish = computed(
  () =>
    !!catalog.value && allowed(catalog.value, "source:publish") && !data.scope,
);
const entries = ref<Entry[]>([]);
const current = ref<Entry>();
const personal = ref<Shelf>();
const draft = ref<Draft>();
const steps = ref<Turn[]>([]);
const output = ref<Output>();
const compared = ref<Output>();
const path = ref<Filter[]>([]);
const mode = ref<CascadeMode>("path");
const guides = ref<Record<string, Guide>>({});
const controls = ref<Record<string, string[]>>({});
const search = ref(""),
  scope = ref("all"),
  page = ref(0);
const ready = ref(false),
  previewNode = ref<HTMLElement>();
const items = computed(() => shelf(entries.value, search.value, scope.value));
const shown = computed(() =>
  items.value.slice(page.value * 7, page.value * 7 + 7),
);
const versions = computed(() =>
  entries.value
    .filter((x) => x.series === current.value?.series)
    .sort((a, b) => b.revision - a.revision),
);
const selected = computed(() => filters(path.value));
const operated = computed(
  () => current.value?.state === "已共享" || current.value?.state === "待复核",
);
let disposed = false,
  clock: number | undefined,
  checking = false,
  epoch = 0;
watch([scope, search], () => (page.value = 0));
function canLeave() {
  return (
    !draft.value ||
    askDiscard(
      "看板修改",
      "离开后，本次编辑的组件和布局将丢失。已保存的看板版本不受影响。",
    )
  );
}
defineExpose({ canLeave });
function clear() {
  personal.value = undefined;
  compared.value = undefined;
  output.value = undefined;
  path.value = [];
  controls.value = {};
  mode.value = "path";
  guides.value = {};
  current.value = undefined;
}
function close() {
  draft.value = undefined;
  steps.value = [];
  clear();
  error.value = "";
}
async function cancel() {
  if (await canLeave()) close();
}
async function request<T>(part: string, body: object) {
  return api<T>("boards" + part + suffix, { dataset: pick, ...body });
}
async function list() {
  const v = await api<Entry[]>("boards" + suffix);
  if (disposed) return;
  entries.value = v;
  ready.value = true;
  if (page.value * 7 >= items.value.length) page.value = 0;
}
async function render(next: Filter[] = [], nextMode: CascadeMode = mode.value) {
  if (!current.value?.active) return;
  const id = current.value.id;
  compared.value = undefined;
  output.value = undefined;
  let v: Output;
  try {
    v = await request<Output>("/render", {
      id,
      filters: filters(next),
      cascade: cascade(nextMode, next),
    });
  } catch (e) {
    if (id === current.value?.id) {
      path.value = [];
      controls.value = {};
      guides.value = {};
    }
    throw e;
  }
  if (disposed || id !== current.value?.id) return;
  if (v.state && v.state !== current.value.state) {
    current.value.state = v.state;
    current.value.reviewable = false;
  }
  output.value = v;
  controls.value = v.controls;
  guides.value = v.guides;
  mode.value = nextMode;
  path.value = next;
}
async function open(entry: Entry) {
  close();
  current.value = entry;
  if (!entry.active) return;
  if (entry.state !== "待复核") {
    const shelf = await viewRequest(entry.id, { action: "list" });
    if (disposed || entry.id !== current.value?.id) return;
    personal.value = shelf;
  }
  const preferred = personal.value?.items.find(
    (v) => v.key === personal.value?.pinned,
  );
  await applyView(preferred);
}
function viewRequest(id: string, change: object) {
  return api<Shelf>("boards/render" + suffix + "&views=true", {
    dataset: pick,
    id,
    ...change,
  });
}
function applyView(view?: PersonalView) {
  return render(view?.path ?? [], view?.mode ?? "path");
}
async function editView(edit: EditView) {
  const id = current.value?.id;
  if (!id || !personal.value || !output.value) return;
  try {
    const next = await viewRequest(id, {
      ...edit,
      revision: personal.value.revision,
      ...(edit.action === "create" || edit.action === "update"
        ? { path: path.value, mode: mode.value }
        : {}),
    });
    if (!disposed && id === current.value?.id) personal.value = next;
  } catch (e) {
    if (
      !disposed &&
      id === current.value?.id &&
      (e as { status?: number }).status !== 422
    )
      close();
    throw e;
  }
}
async function previewPeriod(period: Filter) {
  const id = current.value?.id;
  const next = withPeriod(path.value, period, mode.value);
  try {
    const preview = await request<Output>("/render", {
      id,
      filters: filters(next),
      cascade: cascade(mode.value, next),
    });
    return preview.widgets;
  } catch (e) {
    if (
      !disposed &&
      id === current.value?.id &&
      (e as { status?: number })?.status !== 422
    ) {
      close();
      error.value = "无法复核当前看板，已清除结果，请重新打开";
    }
    throw e;
  }
}
function select(field: string, value: string | string[]) {
  const picked = Array.isArray(value) ? value : value ? [value] : [];
  const prev = path.value.find((f) => f.field === field);
  if (
    sameValues(prev, picked) ||
    picked.some(
      (v) => !controls.value[field]?.includes(v) && !valuesOf(prev).includes(v),
    )
  )
    return;
  void run(() => render(change(path.value, field, picked, mode.value)));
}
async function compareVersions() {
  const base = current.value;
  if (
    !base?.latest ||
    !base.owned ||
    !output.value?.changes?.length ||
    path.value.length
  )
    return;
  const preview = start(base.title, base.id, output.value.widgets);
  const result = await request<Output>(
    "/render",
    payload({ ...preview, upgrade: true }),
  );
  if (!disposed && current.value?.id === base.id) compared.value = result;
}
async function edit(seed?: Seed, base?: Entry, adopt?: Output) {
  const history = await api<{ items: Turn[] }>("ask", {
    dataset: pick,
    mode: "history",
  });
  if (disposed) return;
  let fresh: Draft = { title: data.name.slice(0, 46) + "看板", widgets: [] };
  if (base) {
    const v = adopt ?? (await request<Output>("/render", { id: base.id }));
    fresh = start(base.title, base.id, v.widgets);
    if (adopt) fresh.upgrade = true;
  }
  if (seed) fresh.widgets.push(tile(seed.turn, seed.chart));
  clear();
  steps.value = history.items;
  draft.value = fresh;
}
async function preview() {
  if (!draft.value) return;
  output.value = undefined;
  const v = await request<Output>("/render", payload(draft.value));
  output.value = v;
  await nextTick();
  previewNode.value?.scrollIntoView({ block: "start", behavior: "smooth" });
}
async function save(shared: boolean) {
  if (!draft.value || !output.value) return;
  if (
    shared &&
    !(await confirmAction(
      "提交看板共享申请",
      "独立复核通过后，本数据集的授权成员将按各自权限查看此版本。",
      "提交复核",
      "review",
    ))
  )
    return;
  const result = await request<{ id: string }>("", {
    ...payload(draft.value),
    shared,
  });
  await afterSave(result.id);
}
async function afterSave(id: string) {
  if (disposed) return;
  close();
  scope.value = "all";
  search.value = "";
  await list();
  if (disposed) return;
  const entry = entries.value.find((x) => x.id === id);
  if (entry) await open(entry);
}
async function transition(action: "withdraw" | "approve" | "reject") {
  if (!current.value) return;
  const id = current.value.id;
  const withdrawal = action === "withdraw";
  if (
    !(await confirmAction(
      {
        withdraw: "撤回看板共享",
        approve: "通过看板共享申请",
        reject: "退回看板共享申请",
      }[action],
      {
        withdraw: "授权成员将无法再查看当前共享版本。",
        approve: "授权成员将按各自权限查看此版本。",
        reject: "此版本将退回给申请人，不会向授权成员共享。",
      }[action],
      { withdraw: "撤回共享", approve: "通过共享", reject: "退回申请" }[action],
      action === "approve" ? "review" : "warning",
    ))
  )
    return;
  clear();
  await request(
    withdrawal ? "" : "/review",
    withdrawal ? { withdraw: id } : { id, approve: action === "approve" },
  );
  await list();
  const revised = entries.value.find((x) => x.id === id);
  if (revised) await open(revised);
  else close();
}
async function resume(index: number) {
  if (!current.value) return;
  const id = current.value.id;
  let turn: Turn | undefined;
  await run(async () => {
    output.value = undefined;
    turn = await request<Turn>("/render", {
      id,
      filters: selected.value,
      cascade: cascade(mode.value, path.value),
      resume: index,
    });
  });
  if (turn && !disposed) emit("ask", turn.id);
}
function refresh() {
  close();
  entries.value = [];
  return list();
}
// 后台撤回共享或撤销数据权限时，目录、原图和未保存的预览都需失效。
async function verify() {
  if (document.hidden || busy.value || disposed || checking || !ready.value)
    return;
  checking = true;
  const rev = epoch;
  const old = catalog.value;
  try {
    const cat = await api<Catalog>("catalog");
    if (disposed || old !== catalog.value || rev !== epoch) return;
    const now = cat.datasets?.find((c) => c.id === data.id);
    if (
      !now ||
      signature(now) !== signature(data) ||
      !allowed(cat, "board:read") ||
      !allowed(cat, "board:render") ||
      old?.user !== cat.user ||
      editor.value !== allowed(cat, "board:edit")
    ) {
      close();
      entries.value = [];
      catalog.value = cat;
      error.value = "数据集或授权已变更，已清除看板，请重新选择";
      return;
    }
    const fresh = await api<Entry[]>("boards" + suffix);
    if (disposed || rev !== epoch) return;
    entries.value = fresh;
    if (current.value) {
      const same = fresh.find((x) => x.id === current.value?.id);
      if (!same || (!same.active && current.value.active)) {
        close();
        error.value = "看板已撤回或不可访问，结果已清除";
      } else current.value = same;
    }
  } catch {
    if (!disposed && rev === epoch) {
      close();
      entries.value = [];
      error.value = "无法核验授权，已清除看板，请刷新";
    }
  } finally {
    checking = false;
  }
}
watch(busy, () => epoch++, { flush: "sync" });
function beforeLeave(e: BeforeUnloadEvent) {
  if (draft.value) e.preventDefault();
}
onMounted(() => {
  clock = window.setInterval(verify, 20000);
  document.addEventListener("visibilitychange", verify);
  window.addEventListener("focus", verify);
  window.addEventListener("beforeunload", beforeLeave);
  loadPage(async () => {
    await list();
    if (props.seed && editor.value) {
      const seed = props.seed;
      emit("consumed");
      await edit(seed);
    }
  });
});
onUnmounted(() => {
  disposed = true;
  window.clearInterval(clock);
  document.removeEventListener("visibilitychange", verify);
  window.removeEventListener("focus", verify);
  window.removeEventListener("beforeunload", beforeLeave);
});
</script>
<template>
  <div class="ds canvas">
    <template v-if="draft">
      <p v-if="draft.upgrade">
        正在使用当前指标编辑新版。请核对组件标题、筛选条件和试算结果，保存不会改写原作品。
      </p>
      <CanvasEditor
        v-model="draft"
        :items="steps"
        :dataset="data"
        :preview="output"
        :publish="publish"
        @save="(s) => run(() => save(s))"
        @preview="run(preview)"
        @cancel="cancel"
        @invalidate="output = undefined"
      />
      <div v-if="output" class="title" ref="previewNode">
        <h2>画布预览</h2>
        <small>按当前账号可见范围计算 · 保存后可联动</small
        ><button
          class="link"
          @click="previewNode?.closest('.canvas')?.scrollIntoView()"
        >
          返回编辑
        </button>
      </div>
    </template>
    <template v-else-if="!current">
      <div class="title">
        <div>
          <h1>BI 看板</h1>
          <small
            >{{ data.name }} · 数据集 v{{ data.version }} ·
            {{ time(data.time) }}</small
          >
        </div>
        <div class="bar">
          <button aria-label="刷新看板" :disabled="busy" @click="run(refresh)">
            <RefreshCw :size="16" />
          </button>
          <button :disabled="busy" @click="emit('ask')">
            去问数<ArrowRight :size="15" />
          </button>
          <button
            class="primary"
            v-if="editor"
            :disabled="busy"
            @click="run(() => edit())"
          >
            <Plus :size="16" />新建看板
          </button>
        </div>
      </div>
      <section class="library">
        <div class="bar kinds">
          <button
            v-for="[key, name] in [
              ['all', '全部作品'],
              ['mine', '我的'],
              ['shared', '已共享'],
              ['review', '待我复核'],
            ]"
            :key="key"
            :aria-pressed="scope === key"
            @click="scope = key"
          >
            {{ name }}
          </button>
          <div class="search">
            <Search :size="16" /><input
              type="search"
              v-model="search"
              aria-label="搜索看板"
              placeholder="搜索看板名称"
            />
          </div>
        </div>
        <div v-if="!shown.length && ready" class="empty">
          <LayoutDashboard :size="36" />
          <h2>
            {{
              entries.length ? "没有匹配的看板" : "当前数据集还没有可查看的看板"
            }}
          </h2>
          <p v-if="!entries.length">
            {{
              editor
                ? "先问一个业务问题，再从结果中保存图表。"
                : "审核通过的共享作品将在这里显示。"
            }}
          </p>
          <button
            v-if="entries.length"
            @click="
              scope = 'all';
              search = '';
            "
          >
            重置筛选
          </button>
          <button v-else @click="emit('ask')">
            前往智能问数<ArrowRight :size="15" />
          </button>
        </div>
        <button
          v-for="x in shown"
          :key="x.id"
          class="board-item"
          :disabled="busy"
          @click="run(() => open(x))"
        >
          <span class="symbol"><LayoutDashboard :size="20" /></span>
          <span class="name"
            ><b>{{ x.title }}</b
            ><small
              >v{{ x.revision }} · {{ x.size }} 个组件 ·
              {{ x.owned ? "我创建的" : "来自共享"
              }}{{ x.locked ? " · 含历史指标" : "" }}</small
            ></span
          >
          <span class="state">{{
            x.active ? x.state : x.renewable ? "待换版" : "口径已失效"
          }}</span>
          <small>{{ time(x.time) }}</small>
          <ChevronRight :size="16" />
        </button>
        <div class="bar pages" v-if="items.length > 7">
          <small>共 {{ items.length }} 个作品</small
          ><button :disabled="!page" @click="page--">
            <ChevronLeft :size="14" />上一页</button
          ><small>{{ page + 1 }} / {{ Math.ceil(items.length / 7) }}</small
          ><button :disabled="(page + 1) * 7 >= items.length" @click="page++">
            下一页<ChevronRight :size="14" />
          </button>
        </div>
      </section>
    </template>
    <template v-else>
      <button class="link" :disabled="busy" @click="close">
        <ArrowLeft :size="15" />返回看板目录
      </button>
      <div class="title">
        <div>
          <div class="bar">
            <h1>{{ current.title }}</h1>
            <span class="state">{{ current.state }}</span>
          </div>
          <small
            >{{ data.name }} · 数据集 v{{ current.version }} ·
            {{ current.size }} 个组件 · 保存于 {{ time(current.time) }}</small
          >
        </div>
        <div class="bar">
          <select
            aria-label="看板版本"
            :value="current.id"
            :disabled="busy"
            @change="
              (e) =>
                run(() =>
                  open(
                    versions.find(
                      (x) => x.id === (e.target as HTMLSelectElement).value,
                    )!,
                  ),
                )
            "
          >
            <option v-for="v in versions" :key="v.id" :value="v.id">
              v{{ v.revision }} · {{ v.state }}
            </option>
          </select>
          <button
            v-if="current.owned && operated && editor"
            :disabled="busy"
            @click="run(() => transition('withdraw'))"
          >
            撤回共享
          </button>
          <button
            v-if="current.active && editor && current.latest && !current.locked"
            :disabled="busy"
            @click="run(() => edit(undefined, current))"
          >
            <SquarePen :size="15" />编辑新版本
          </button>
          <button
            v-if="current.active"
            :disabled="busy"
            aria-label="重算看板"
            @click="
              run(() =>
                personal || current!.state === '待复核'
                  ? render(path)
                  : open(current!),
              )
            "
          >
            <RefreshCw :size="15" />
          </button>
        </div>
      </div>
      <BoardVersions
        v-if="output?.changes?.length"
        :saved="output"
        :updated="compared"
        :author="editor && current.owned && current.latest"
        :filtered="!!path.length"
        @compare="run(compareVersions)"
        @adopt="run(() => edit(undefined, current, compared))"
        @cancel="compared = undefined"
      />
      <section v-if="current.reviewable" class="bar review">
        <Layers3 :size="18" /><span>{{
          current.locked
            ? "指标已换版，请退回作者重新核对。"
            : "请核对标题、口径和筛选范围，授权成员将按各自权限查看。"
        }}</span>
        <button :disabled="busy" @click="run(() => transition('reject'))">
          <X :size="15" />退回
        </button>
        <button
          class="primary"
          :disabled="busy || !output || !!path.length || !!current.locked"
          @click="run(() => transition('approve'))"
        >
          <Check :size="15" />通过共享
        </button>
      </section>
      <BoardRenewal
        v-if="current.renewable"
        :key="current.id + current.state"
        :base="current"
        :data="data"
        :on-saved="afterSave"
      />
      <section v-else-if="!current.active">
        此版本无法直接查看。请切换到最新看板版本，或使用当前口径重新制作。
      </section>
      <BoardFilters
        v-else-if="Object.keys(controls).length"
        :controls="controls"
        :guides="guides"
        :preview-period="previewPeriod"
        @period="(period) => run(() => render(withPeriod(path, period, mode)))"
        :path="path"
        :mode="mode"
        @select="select"
        @restore="(length) => run(() => render(path.slice(0, length)))"
        @switch="(m) => run(() => render(path, m))"
      >
        <BoardViews
          v-if="personal"
          :shelf="personal"
          :mode="mode"
          :path="path"
          @apply="(view) => run(() => applyView(view))"
          @edit="(change) => run(() => editView(change), '个人视图已更新')"
        />
      </BoardFilters>
    </template>
    <div class="board-grid" v-if="output">
      <BoardWidget
        v-for="(w, i) in output.widgets"
        :key="i"
        :widget="w"
        :linked="Object.hasOwn(output.controls, w.answer.group)"
        :targets="
          Object.hasOwn(output.controls, w.answer.group)
            ? output.controls[w.answer.group]
            : undefined
        "
        :preview="!!draft"
        :locked="output.changes?.some((c) => c.index === i)"
        @select="select"
        @back="
          (order, field) => run(() => render(returnTo(path, order, field)))
        "
        @resume="resume(i)"
      />
    </div>
  </div>
</template>
<style scoped>
.canvas {
  min-width: 0;
}
.title,
.bar,
.search {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.bar select {
  margin: 0;
  width: auto;
  max-width: 100%;
}
.bar h1 {
  max-width: 100%;
}
.bar input {
  margin: 0;
}
.library {
  padding: 0 22px;
}
.kinds {
  padding: 16px 0;
  border-bottom: 1px solid var(--edge);
  gap: 5px;
}
.kinds button {
  border: 1px solid transparent;
  padding: 8px 10px;
}
.kinds button[aria-pressed="true"],
.symbol,
.state {
  color: var(--green);
  background: var(--tint);
}
.search {
  margin-left: auto;
  position: relative;
}
.search svg {
  position: absolute;
  left: 11px;
  color: var(--muted);
}
.search input {
  padding-left: 34px;
}
.canvas .board-item {
  display: grid;
  width: 100%;
  grid-template-columns: auto minmax(0, 1fr) auto auto auto;
  gap: 18px;
  border-width: 0 0 1px;
  border-radius: 0;
  align-items: center;
  text-align: left;
  padding: 17px 6px;
  white-space: normal;
}
.canvas .board-item:hover {
  background: var(--bg);
}
.name b {
  display: block;
  margin-bottom: 5px;
  font-size: 16px;
}
.symbol {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 10px;
}
.state {
  border-radius: 6px;
  font-size: 13px;
  padding: 4px 8px;
  white-space: nowrap;
}
.empty {
  padding: 55px 10px;
  text-align: center;
  display: grid;
  justify-items: center;
  gap: 10px;
}
.empty svg {
  color: var(--green);
}
.empty p {
  margin: 0 0 8px;
}
.pages {
  justify-content: flex-end;
  padding: 14px;
}
.review {
  padding: 14px 18px;
}
.review span {
  flex: 1;
  min-width: 170px;
}
.board-grid {
  display: grid;
  grid-template-columns: repeat(12, minmax(0, 1fr));
  gap: 16px;
  margin: 16px 0;
}
@media (max-width: 820px) {
  .library {
    padding: 0 12px;
  }
  .search {
    width: 100%;
  }
  .canvas .board-item {
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 7px;
  }
  .board-item > .symbol,
  .board-item > svg {
    display: none;
  }
  .kinds button {
    font-size: 13px;
    padding: 5px;
  }
  .board-grid {
    gap: 10px;
  }
}
</style>
