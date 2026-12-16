<script setup lang="ts">
import { computed, ref, onMounted } from "vue";
import {
  Plus,
  Search,
  FilePlus2,
  RefreshCw,
  GitBranch,
  History,
  SquareFunction,
  ChevronRight,
} from "lucide-vue-next";
import { api, run, loadPage, busy, allowed, type Catalog } from "./api";
import { basics, matches, date } from "./semantics/book";
import {
  start,
  axes,
  labels,
  formula,
  category,
  percentage,
  downstream,
  type Entry,
  type Book,
  type ChartUse,
} from "./metrics/model";
import MetricEditor from "./metrics/MetricEditor.vue";
import MetricDiff from "./metrics/MetricDiff.vue";
import "./metrics/metrics.css";
const props = defineProps<{ cat: Catalog; refresh: () => Promise<void> }>();
const book = ref<Book>(),
  boards = ref<ChartUse[]>([]),
  form = ref<InstanceType<typeof MetricEditor>>(),
  editing = ref<Entry>();
defineExpose({ canLeave: () => form.value?.canLeave() ?? true });
const stage = ref("已发布"),
  selected = ref(""),
  q = ref(""),
  kind = ref(""),
  confirming = ref(false);
const editor = computed(
  () =>
    !!book.value?.manager &&
    allowed(props.cat, "definition:edit") &&
    !!props.cat.active,
);
function metric(e: Entry) {
  return e.rule.operation !== "alias";
}
const live = computed(() => [
  ...(book.value?.active || []).filter(metric),
  ...basics(props.cat),
]);
const history = computed(() => (book.value?.versions || []).filter(metric));
const groups = computed<Record<string, Entry[]>>(() => ({
  已发布: live.value,
  草稿: (book.value?.metricDrafts || []).map((d) => ({
    id: "draft-" + d.rule.key,
    rule: d.rule,
    state: "草稿",
    submitted: d.saved,
    version: 0,
  })),
  待复核: history.value.filter((v) => v.state === "待复核"),
  已退回: history.value.filter((v) => v.state === "已退回"),
  历史版本: history.value.filter((v) => v.state === "已发布"),
}));
const list = computed(() =>
  groups.value[stage.value].filter(
    (v) =>
      (!kind.value || kind.value === category(v)) &&
      (matches(v.rule, "", q.value) ||
        v.rule.domain?.includes(q.value) ||
        v.rule.owner?.includes(q.value)),
  ),
);
const item = computed(
  () => list.value.find((v) => v.id === selected.value) || list.value[0],
);
const previous = computed(() =>
  book.value?.active.find((v) => v.rule.key === item.value?.rule.key),
);
const blocked = computed(() => book.value?.blocked.includes(item.value?.id));
const used = computed(() =>
  downstream(item.value.rule.key, book.value?.active || []),
);
const pinned = computed(() =>
  boards.value.filter((b) =>
    b.metrics?.some((m) => m.startsWith(item.value.rule.key + "@")),
  ),
);
const versions = computed(() =>
  history.value.filter(
    (v) => v.rule.key === item.value.rule.key && v.state === "已发布",
  ),
);
const pending = computed(() => item.value.state === "待复核");
function show(tab: string, id = "") {
  stage.value = tab;
  selected.value = id;
  kind.value = "";
  q.value = "";
  confirming.value = false;
}
async function load() {
  book.value = await api<Book>("definitions?workspace=true");
  boards.value = allowed(props.cat, "board:read")
    ? await api<ChartUse[]>("boards")
    : [];
  if (!book.value.manager) show("已发布");
}
async function saved(tab: string, id: string) {
  editing.value = undefined;
  await props.refresh();
  await load();
  show(tab, id);
  window.scrollTo(0, 0);
}
function create(rate = false) {
  editing.value = { rule: start(rate), id: "new", state: "新建", version: 0 };
  window.scrollTo(0, 0);
}
async function change(action: string, tab: string, payload: unknown) {
  const data = await api<Entry>("definitions" + action, payload);
  await saved(tab, data.id);
}
function select(id: string) {
  selected.value = id;
  confirming.value = false;
  if (window.innerWidth < 1180)
    requestAnimationFrame(() =>
      document.querySelector(".mx-details")?.scrollIntoView(),
    );
}
onMounted(() => loadPage(load));
</script>
<template>
  <div class="metrics">
    <MetricEditor
      v-if="editing && book"
      ref="form"
      :cat="cat"
      :book="book"
      :initial="editing"
      :saved="saved"
      @close="editing = undefined"
    />
    <template v-else>
      <div class="title">
        <div>
          <h1>指标管理</h1>
          <p>核对计算口径、引用关系与生效版本</p>
        </div>
        <div class="mx-actions">
          <button
            :disabled="busy"
            aria-label="刷新指标"
            @click="
              run(async () => {
                await refresh();
                await load();
              })
            "
          >
            <RefreshCw :size="16" />
          </button>
          <template v-if="editor"
            ><button @click="create(true)" :disabled="busy">
              <FilePlus2 :size="16" />使用退款率样例
            </button>
            <button class="primary" @click="create()" :disabled="busy">
              <Plus :size="16" />新建指标
            </button></template
          >
        </div>
      </div>
      <p v-if="!cat.active">请先前往数据连接，发布首批销售数据。</p>
      <template v-if="book">
        <div class="mx-nav" v-if="book.manager">
          <button
            v-for="(items, k) in groups"
            :aria-pressed="stage === k"
            :disabled="busy"
            @click="show(k)"
            :key="k"
          >
            {{ k }} <small>{{ items.length }}</small>
          </button>
        </div>
        <div class="mx-layout">
          <div class="mx-table">
            <div class="mx-tools">
              <div>
                <Search :size="16" /><input
                  aria-label="查找指标"
                  type="search"
                  v-model.trim="q"
                  placeholder="名称、编码、业务域或责任人"
                />
              </div>
              <select aria-label="指标类型" v-model="kind">
                <option value="">全部类型</option>
                <option>原子指标</option>
                <option>引用指标</option>
                <option>复合指标</option>
              </select>
            </div>
            <div class="mx-line mx-head">
              <span>指标名称</span><span>类型与口径</span><span>版本</span
              ><span>责任人</span>
            </div>
            <button
              class="mx-line"
              v-for="v of list"
              :key="v.id"
              :aria-pressed="v.id === item.id"
              @click="select(v.id)"
              :disabled="busy"
            >
              <span
                ><b>{{ v.rule.name }}</b
                ><small>{{ v.rule.key }}</small></span
              >
              <span
                >{{ category(v)
                }}<small>{{ formula(v.rule, cat, v) }}</small></span
              >
              <span
                >{{ v.version ? "v" + v.version : "草稿"
                }}<small>{{ percentage(v) ? "百分比" : "金额" }}</small></span
              >
              <span
                >{{ v.rule.owner || "未指定"
                }}<small>{{ v.rule.domain }}</small></span
              >
            </button>
            <p v-if="!list.length">
              没有符合条件的指标。<button class="link" @click="show('已发布')">
                返回全部指标
              </button>
            </p>
            <small v-else>共 {{ list.length }} 项</small>
          </div>
          <aside v-if="item" class="mx-details">
            <div class="title">
              <small>{{ item.rule.domain }} / {{ item.rule.objectName }}</small>
              <span :class="{ 'mx-warn': blocked }">{{
                blocked ? "绑定停用" : item.state
              }}</span>
            </div>
            <h2>
              {{ item.rule.name }}
              <small v-if="item.version">v{{ item.version }}</small>
            </h2>
            <p>{{ item.rule.description }}</p>
            <div class="mx-expression">
              <SquareFunction :size="17" />{{ formula(item.rule, cat, item) }}
              {{ item.rule.operation === "ratio" ? "× 100%" : "" }}
            </div>
            <dl>
              <dt>展示单位</dt>
              <dd>
                {{
                  percentage(item)
                    ? "百分比 · 分母为零时无值"
                    : "元 · 原始单位为分"
                }}
              </dd>
              <dt>统计周期</dt>
              <dd>按事件日归属，比较两个完整周</dd>
              <dt>适用维度</dt>
              <dd>
                {{
                  axes(item)
                    .map((k) => labels[k])
                    .join("、") || "仅合计"
                }}
              </dd>
              <dt>生效时间</dt>
              <dd>
                {{
                  item.state === "基础口径"
                    ? "随销售数据集发布"
                    : item.state === "已发布"
                      ? date(item.reviewed) || "已发布"
                      : "尚未生效"
                }}
              </dd>
              <template v-if="item.origin"
                ><dt>送审批次</dt>
                <dd>
                  {{ item.origin.batch }} · {{ item.origin.column }}
                </dd></template
              >
            </dl>
            <MetricDiff
              v-if="previous && previous.id !== item.id"
              :before="previous.rule"
              :rule="item.rule"
              :cat="cat"
            />
            <p v-if="item.restoredFrom">由历史版本恢复送审</p>
            <p v-if="pending && book.mine?.includes(item.id)">
              本人提交的版本需由其他复核人审核。
            </p>
            <div class="mx-actions" v-if="editor || book.manager">
              <template
                v-if="
                  pending &&
                  allowed(cat, 'definition:approve') &&
                  !book.mine?.includes(item.id)
                "
              >
                <button
                  :disabled="busy"
                  @click="
                    run(
                      () =>
                        change('/review', '已退回', {
                          id: item.id,
                          approve: false,
                        }),
                      '已退回指标',
                    )
                  "
                >
                  退回
                </button>
                <button
                  class="primary"
                  :disabled="busy || blocked"
                  @click="
                    run(
                      () =>
                        change('/review', '已发布', {
                          id: item.id,
                          approve: true,
                        }),
                      '已发布指标',
                    )
                  "
                >
                  通过并发布
                </button>
              </template>
              <button
                v-if="editor && !pending && item.state !== '基础口径'"
                :disabled="busy"
                @click="editing = item"
              >
                {{ item.state === "草稿" ? "继续编辑" : "编辑新版本" }}
              </button>
              <button
                v-if="item.state === '草稿'"
                :disabled="busy"
                @click="
                  confirming
                    ? run(
                        () =>
                          change('?action=discardMetric', '草稿', item.rule),
                        '已删除草稿',
                      )
                    : (confirming = true)
                "
              >
                {{ confirming ? "确认删除" : "删除草稿" }}
              </button>
              <button
                v-if="
                  editor &&
                  allowed(cat, 'definition:restore') &&
                  item.state === '已发布' &&
                  previous?.id !== item.id
                "
                :disabled="busy || blocked"
                @click="
                  run(
                    () => change('/restore', '待复核', { id: item.id }),
                    '已提交恢复申请',
                  )
                "
              >
                恢复并送审
              </button>
            </div>
            <h3><GitBranch :size="16" />影响分析</h3>
            <p>
              下游口径 {{ used.length }} 项 · 可见看板 {{ pinned.length }} 个
            </p>
            <div v-for="v of used" :key="v.id">
              {{ v.rule.name }} · v{{ v.version }}
            </div>
            <div v-for="(board, i) in pinned" :key="i">
              {{ board.title }} · v{{ board.revision }}
              <p>
                锁定
                {{
                  board.metrics
                    ?.filter((m) => m.startsWith(item.rule.key + "@"))
                    .join("、")
                }}
              </p>
            </div>
            <small>已保存的看板和下游口径保留原版本。</small>
            <template v-if="versions.length"
              ><h3><History :size="16" />发布记录</h3>
              <button
                class="mx-revision"
                v-for="v of versions"
                :key="v.id"
                :disabled="busy"
                @click="show('历史版本', v.id)"
              >
                <b>v{{ v.version }}</b
                >{{ date(v.reviewed) }} <ChevronRight :size="16" /></button
            ></template>
          </aside>
        </div>
      </template>
    </template>
  </div>
</template>
