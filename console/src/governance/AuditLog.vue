<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  ArrowLeft,
  ChevronLeft,
  ChevronRight,
  Download,
  Search,
  History,
  RefreshCw,
  RotateCcw,
  ScanSearch,
} from "lucide-vue-next";
import { api, busy, run } from "../api";
import {
  dates,
  initial,
  stamp,
  outcomes,
  quick,
  route,
  outcomeText,
  validate,
  maxExport,
  fingerprint,
  type Filter,
  type Category,
  type Result,
  type Row,
} from "./audit";

type Page = Result & { filter: Filter; trail: string[] };
const draft = ref(initial()),
  page = ref<Page>(),
  previous = ref<Page>();
const focus = computed(() => page.value?.focus);
const dirty = computed(
  () =>
    !!page.value &&
    !focus.value &&
    JSON.stringify(draft.value) !== JSON.stringify(page.value.filter),
);
const count = computed(
  () => page.value?.counts[page.value.filter.outcome] ?? 0,
);
const currentPeriod = computed(() =>
  quick.find(
    (key) =>
      dates(key).start === draft.value.start &&
      dates(key).end === draft.value.end,
  ),
);
const endpoints = [
  "/ask",
  "/catalog",
  "/boards",
  "/boards/render",
  "/boards/review",
  "/policies",
  "/sources",
  "/definitions",
  "/definitions/review",
  "/audit",
  "/audit/export",
];
function top() {
  window.scrollTo(0, 0);
}
async function load(filter: Filter, trail = [""], ceiling = "", anchor = "") {
  const msg = validate(filter);
  if (msg) throw Error(msg);
  const data = await api<Result>(
    route(filter, ceiling, trail[trail.length - 1], anchor),
  );
  page.value = { ...data, filter, trail };
  if (!anchor) draft.value = { ...filter };
}
function query(reset = false) {
  void run(() => load(reset ? initial() : { ...draft.value }));
}
function narrow(outcome: Category) {
  const p = page.value;
  if (p && !dirty.value)
    void run(() =>
      load({ ...p.filter, outcome }, [""], p.ceiling, focus.value?.seq),
    );
}
function move(next: boolean) {
  const p = page.value;
  if (!p || dirty.value) return;
  const trail = next
    ? [...p.trail, p.items[p.items.length - 1].seq]
    : p.trail.slice(0, -1);
  void run(async () => {
    await load(p.filter, trail, p.ceiling, focus.value?.seq);
    top();
  });
}
function inspect(r: Row) {
  const p = page.value;
  if (!p || dirty.value) return;
  void run(async () => {
    await load(initial(), [""], p.ceiling, r.seq);
    previous.value = p;
    top();
  });
}
function back() {
  const p = previous.value;
  if (p)
    void run(async () => {
      await load(p.filter, p.trail, p.ceiling);
      previous.value = undefined;
      top();
    });
}
function download() {
  const p = page.value;
  if (!p || !count.value || dirty.value || count.value > maxExport) return;
  void run(
    async () => {
      const { save } = await import("./auditWorkbook");
      const data = await api<Pick<Result, "items" | "more">>(
        route(p.filter, p.ceiling, "", p.focus?.seq, true),
      );
      if (data.more || data.items.length !== count.value)
        throw Error("结果已变化，请重新查询后导出");
      await save(data.items);
    },
    "已生成 " + count.value + " 条审计记录的工作簿",
  );
}
onMounted(() => query());
</script>
<template>
  <div class="audit-heading title">
    <div>
      <h1>审计记录</h1>
      <p>当前租户 · 智能问数访问决策 · 北京时间</p>
    </div>
    <button v-if="!focus" @click="query()" :disabled="busy || dirty">
      <RefreshCw :size="15" />刷新记录
    </button>
    <button v-else @click="back" :disabled="busy">
      <ArrowLeft :size="15" />返回检索结果
    </button>
  </div>
  <div class="gv-audit">
    <form v-if="!focus" @submit.prevent="query()">
      <fieldset :disabled="busy">
        <div class="period">
          <span>访问日期</span>
          <button
            v-for="key in quick"
            type="button"
            :key="key"
            :aria-pressed="currentPeriod === key"
            @click="Object.assign(draft, dates(key))"
          >
            {{ key }}
          </button>
          <div class="range">
            <input
              aria-label="审计开始日期"
              v-model="draft.start"
              type="date"
            /><span>至</span
            ><input aria-label="审计结束日期" v-model="draft.end" type="date" />
          </div>
        </div>
        <div class="filters">
          <label
            >账号编号<input
              inputmode="numeric"
              maxlength="19"
              v-model.trim="draft.actor"
              placeholder="完整 StaffOS 编号"
          /></label>
          <label
            >访问接口<input
              list="audit-endpoints"
              v-model.trim="draft.action"
              maxlength="100"
              placeholder="选择或输入完整路径" /><datalist id="audit-endpoints">
              <option
                v-for="path in endpoints"
                :key="path"
                :value="path"
              ></option></datalist
          ></label>
          <label
            >关键词<input
              type="search"
              aria-label="审计搜索"
              v-model.trim="draft.q"
              maxlength="100"
              placeholder="账号、接口、状态码、策略摘要"
          /></label>
          <label
            >访问结果<select v-model="draft.outcome" aria-label="访问结果">
              <option v-for="(title, key) in outcomes" :key="key" :value="key">
                {{ title }}
              </option>
            </select></label
          >
          <div class="controls">
            <button type="submit" class="primary">
              <Search :size="15" />查询审计</button
            ><button type="button" @click="query(true)">
              <RotateCcw :size="14" />重置
            </button>
          </div>
        </div>
      </fieldset>
    </form>
    <div v-else class="focus-banner">
      <History :size="19" />
      <div>
        <b>账号 {{ focus.actor }} · 事件前后各 5 分钟</b>
        <div>
          {{ stamp(focus.happened) }} · 事件 #{{ focus.seq }} ·
          已包含其他接口的记录
        </div>
        <small
          >指纹差异仅供排查，不能单独确定拒绝原因。需要最新记录时返回检索页刷新。</small
        >
      </div>
    </div>
    <template v-if="page">
      <div v-if="dirty" class="changed" role="status">
        条件已修改，查询后更新结果。<button
          type="button"
          class="link"
          :disabled="busy"
          @click="draft = { ...page.filter }"
        >
          恢复已查条件
        </button>
      </div>
      <div class="categories" aria-label="结果分类">
        <button
          v-for="(title, key) in outcomes"
          :key="key"
          :aria-pressed="page.filter.outcome === key"
          :disabled="busy || dirty"
          @click="narrow(key)"
        >
          <span>{{ title }}</span
          ><b>{{ page.counts[key].toLocaleString() }}</b>
        </button>
      </div>
      <div class="result-head">
        <div>
          <h2>
            {{ outcomes[page.filter.outcome] }} ·
            {{ count.toLocaleString() }} 条
          </h2>
          <small>{{
            count > maxExport
              ? "超过 5000 条，请缩小范围后导出"
              : "按事件编号倒序 · 导出当前筛选的全部匹配记录"
          }}</small>
        </div>
        <button
          @click="download"
          :disabled="busy || dirty || !count || count > maxExport"
        >
          <Download :size="15" />导出 Excel
        </button>
      </div>
      <div v-if="page.items.length" class="gv-scroll">
        <table aria-label="访问决策">
          <thead>
            <tr>
              <th>访问时间 / 事件号</th>
              <th>账号编号</th>
              <th>接口</th>
              <th>结果</th>
              <th>策略指纹</th>
              <th>{{ focus ? "与原事件对比" : "排查" }}</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in page.items"
              :key="row.seq"
              :class="{ anchor: focus?.seq === row.seq }"
            >
              <td data-label="访问时间">
                <time>{{ stamp(row.happened) }}</time
                ><small>#{{ row.seq }}</small>
              </td>
              <td data-label="账号编号">{{ row.actor }}</td>
              <td data-label="接口">{{ row.action }}</td>
              <td data-label="结果">
                <b
                  :class="{
                    ok: row.outcome >= 200 && row.outcome < 300,
                    denial: [401, 403].includes(row.outcome),
                  }"
                  >{{ row.outcome }} · {{ outcomeText(row.outcome) }}</b
                >
              </td>
              <td data-label="策略指纹">
                <details v-if="fingerprint(row.policy)">
                  <summary>{{ row.policy.slice(0, 12) }}</summary>
                  <code>{{ row.policy }}</code>
                </details>
                <small v-else>未生成</small>
              </td>
              <td data-label="排查">
                <button
                  v-if="!focus"
                  type="button"
                  class="link"
                  :disabled="busy || dirty"
                  @click="inspect(row)"
                >
                  <History :size="14" />查看前后
                </button>
                <b v-else-if="row.seq === focus.seq" class="current">原事件</b>
                <small
                  v-else-if="
                    !fingerprint(focus.policy) || !fingerprint(row.policy)
                  "
                  >无法比较</small
                >
                <small v-else-if="row.policy === focus.policy">指纹相同</small>
                <b v-else>指纹不同</b>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-else class="empty">
        <ScanSearch :size="25" />
        <div>未找到符合条件的记录</div>
        <small>可扩大日期范围或切换到全部结果。</small>
      </div>
      <div class="gv-row">
        <button
          :disabled="busy || dirty || page.trail.length === 1"
          @click="move(false)"
        >
          <ChevronLeft :size="15" />上一页
        </button>
        <small
          >第 {{ page.trail.length }} 页 · {{ page.items.length }} 条</small
        >
        <button :disabled="busy || dirty || !page.more" @click="move(true)">
          下一页<ChevronRight :size="15" />
        </button>
      </div>
    </template>
  </div>
</template>
<style scoped>
.audit-heading {
  margin-bottom: 16px;
}
.audit-heading p {
  margin: 0;
}
.gv-audit {
  container-type: inline-size;
}
fieldset {
  border: 0;
  padding: 0;
  margin: 0;
  min-width: 0;
}
.period,
.range,
.result-head,
.controls,
.focus-banner,
.changed {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.period {
  margin-bottom: 15px;
}
.period button {
  padding: 5px 10px;
}
.range {
  margin-left: auto;
  gap: 6px;
}
.range input[type="date"] {
  width: 152px;
  margin: 0;
  padding: 7px;
}
.filters {
  display: grid;
  grid-template-columns: 1fr 1.15fr 1.45fr minmax(120px, 0.85fr) auto;
  align-items: end;
  gap: 12px;
}
label {
  margin: 0;
  font-size: 13px;
  min-width: 0;
}
.controls {
  flex-wrap: nowrap;
}
.controls button {
  white-space: nowrap;
}
.changed {
  margin-top: 14px;
  color: var(--muted);
  font-size: 13px;
}
.categories {
  margin: 20px 0;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.categories button {
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 2px;
  padding: 10px 16px;
  color: var(--muted);
  font-size: 13px;
}
.categories b {
  font-size: 20px;
  background: transparent;
  padding: 0;
  color: var(--ink);
  font-weight: 650;
  line-height: 1.4;
}
.categories [aria-pressed="true"],
.period [aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  border-color: var(--green);
}
.categories [aria-pressed="true"] b {
  color: inherit;
}
.result-head {
  justify-content: space-between;
  margin: 18px 0 14px;
}
.result-head h2 {
  margin: 0 0 3px;
  font-size: 16px;
}
table {
  width: 100%;
  table-layout: fixed;
  min-width: 760px;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
th:first-child {
  width: 20%;
}
th:nth-child(2) {
  width: 16%;
}
th:nth-child(4) {
  width: 17%;
}
th:nth-child(5) {
  width: 17%;
}
th:last-child {
  width: 13%;
}
th,
td {
  padding: 12px 8px;
  white-space: normal;
  text-align: left;
  vertical-align: top;
}
td small {
  display: block;
  font-size: 12px;
}
td button.link {
  padding: 0;
  white-space: nowrap;
  font-size: 13px;
}
.gv-audit .denial {
  background: #feeceb;
  color: #a82f20;
}
.focus-banner,
.anchor,
.gv-audit .current {
  background: var(--tint);
  color: var(--green);
}
.focus-banner {
  align-items: flex-start;
  flex-wrap: nowrap;
  padding: 14px;
  border-radius: 8px;
}
.focus-banner b {
  color: inherit;
  background: transparent;
  padding: 0;
  font-size: 15px;
  font-weight: 600;
}
.focus-banner svg {
  margin-top: 3px;
}
.empty {
  text-align: center;
  padding: 42px;
  color: var(--muted);
  line-height: 1.9;
}
code {
  margin-top: 7px;
  font-size: 12px;
}
@container (max-width:960px) {
  .filters {
    grid-template-columns: 1fr 1fr 1fr;
  }
  .range {
    margin-left: 0;
  }
}
@container (max-width:760px) {
  .filters,
  .categories {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .filters .controls {
    grid-column: 1/-1;
    justify-content: flex-end;
  }
  table,
  tbody,
  tr {
    display: block;
    min-width: 0;
    width: 100%;
  }
  thead {
    display: none;
  }
  tr {
    display: grid;
    gap: 7px;
    border-top: 1px solid var(--edge);
    padding: 14px 5px;
  }
  td {
    display: grid;
    grid-template-columns: 76px minmax(0, 1fr);
    padding: 0;
    border: 0;
    align-items: baseline;
    gap: 3px;
    justify-items: start;
  }
  td:before {
    content: attr(data-label);
    color: var(--muted);
    font-size: 12px;
  }
  td time + small {
    grid-column: 2;
  }
  td details {
    width: 100%;
  }
}
@container (max-width:500px) {
  .period {
    gap: 5px;
  }
  .period > span {
    width: 100%;
  }
  .period button {
    font-size: 12px;
    padding: 6px;
  }
  .range {
    width: 100%;
    flex-wrap: nowrap;
    gap: 4px;
    margin-top: 4px;
  }
  .range input[type="date"] {
    flex: 1;
    width: 0;
    font-size: 12px;
    padding: 7px 3px;
  }
  .filters {
    grid-template-columns: 1fr;
    gap: 9px;
  }
  .categories {
    gap: 8px;
  }
  .categories button {
    padding: 8px 10px;
  }
  .categories b {
    font-size: 17px;
  }
  .gv-audit .gv-row {
    justify-content: space-between;
    gap: 5px;
  }
  .gv-row button {
    padding: 6px;
    font-size: 12px;
    gap: 2px;
  }
}
</style>
