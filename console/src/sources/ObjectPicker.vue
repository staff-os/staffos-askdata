<script setup lang="ts">
import { computed, ref, onBeforeUnmount, nextTick } from "vue";
import {
  ArrowLeft,
  Check,
  ChevronRight,
  ChevronLeft,
  Columns3,
  KeyRound,
  Search,
  Table2,
  X,
} from "lucide-vue-next";
import type { Column } from "./model";

const props = defineProps<{
  objects: string[];
  schema: string;
  label: string;
  fields: string[];
  inspect?: (object: string) => Promise<Column[]>;
}>();
const selected = defineModel<string>({ required: true });
const dialog = ref<HTMLDialogElement>();
const searchInput = ref<HTMLInputElement>();
const search = ref(""),
  columnSearch = ref(""),
  pending = ref(""),
  failed = ref(""),
  loading = ref(false),
  showDetail = ref(false);
const page = ref(1),
  size = 8;
const columns = ref<Column[]>([]);
const confirmed = computed(() =>
  props.objects.includes(selected.value) ? selected.value : "",
);
const qualified = (name: string) => props.schema + "." + name;
const matches = computed(() => {
  const text = search.value.trim().toLowerCase();
  return text
    ? props.objects.filter((v) =>
        (text.includes(".") ? qualified(v) : v).toLowerCase().includes(text),
      )
    : props.objects;
});
const pages = computed(() =>
  Math.max(1, Math.ceil(matches.value.length / size)),
);
const visible = computed(() =>
  matches.value.slice((page.value - 1) * size, page.value * size),
);
const result = computed(() => {
  const text = columnSearch.value.trim().toLowerCase();
  return columns.value.filter((c) =>
    [c.name, c.description].some((v) => v?.toLowerCase().includes(text)),
  );
});
const matched = computed(() =>
  props.fields.filter((k) => columns.value.some((c) => c.name === k)),
);
let request = 0;
function reset() {
  request++;
  pending.value = "";
  columnSearch.value = "";
  failed.value = "";
  loading.value = false;
  columns.value = [];
  showDetail.value = false;
}
onBeforeUnmount(reset);
async function choose(name: string) {
  reset();
  pending.value = name;
  showDetail.value = true;
  const token = request;
  if (!props.inspect) return;
  loading.value = true;
  try {
    const data = await props.inspect(name);
    if (token === request) columns.value = data;
  } catch (error) {
    if (token === request)
      failed.value = error instanceof Error ? error.message : "无法读取结构";
  } finally {
    if (token === request) loading.value = false;
  }
}
function open() {
  reset();
  search.value = "";
  page.value = Math.max(
    1,
    Math.floor(props.objects.indexOf(confirmed.value) / size) + 1,
  );
  if (confirmed.value) void choose(confirmed.value);
  dialog.value?.showModal();
  nextTick(() => {
    if (!showDetail.value || window.innerWidth > 700)
      searchInput.value?.focus();
  });
}
function apply() {
  if (
    !pending.value ||
    loading.value ||
    failed.value ||
    !props.objects.includes(pending.value)
  )
    return;
  selected.value = pending.value;
  dialog.value?.close();
}
function back() {
  reset();
  nextTick(() => searchInput.value?.focus());
}
</script>
<template>
  <div class="db-object">
    <span>{{ label }}</span>
    <div class="db-selection">
      <select
        v-if="objects.length <= 1"
        :aria-label="label"
        v-model="selected"
        :disabled="!objects.length"
      >
        <option disabled value="">
          {{ objects.length ? "请选择对象" : "暂无可选对象" }}
        </option>
        <option v-for="name in objects" :key="name" :value="name">
          {{ qualified(name) }}
        </option>
      </select>
      <button
        v-else
        type="button"
        class="db-open"
        aria-haspopup="dialog"
        @click="open"
      >
        <Table2 :size="16" /><span>{{
          confirmed ? qualified(confirmed) : "请选择表或视图"
        }}</span>
        <small>{{ objects.length }} 个可选</small><ChevronRight :size="16" />
      </button>
      <button
        v-if="objects.length === 1 && inspect"
        type="button"
        aria-haspopup="dialog"
        @click="open"
      >
        <Columns3 :size="15" />查看字段
      </button>
    </div>
    <dialog
      ref="dialog"
      class="db-browser"
      aria-labelledby="table-choice"
      :data-detail="showDetail"
      @close="reset"
    >
      <header>
        <div>
          <h2 id="table-choice">选择表或视图</h2>
          <small>当前模式 · {{ schema }}</small>
        </div>
        <button
          type="button"
          class="dc-link"
          aria-label="关闭对象选择"
          @click="dialog?.close()"
        >
          <X :size="19" />
        </button>
      </header>
      <div class="db-body">
        <div class="db-list">
          <div class="db-filter">
            <Search :size="15" /><input
              type="search"
              ref="searchInput"
              v-model="search"
              aria-label="搜索表或视图"
              placeholder="输入表名或视图名"
              @input="
                page = 1;
                reset();
              "
            />
          </div>
          <div class="db-count" role="status">
            匹配 {{ matches.length }} / {{ objects.length }} 个对象
          </div>
          <div class="db-items">
            <button
              v-for="name in visible"
              :key="name"
              type="button"
              :aria-pressed="pending === name"
              @click="choose(name)"
            >
              <Table2 :size="15" /><span>{{ name }}</span
              ><Check v-if="pending === name" :size="15" />
            </button>
            <div class="db-message" v-if="!matches.length">
              <b>没有匹配的对象</b
              ><button
                type="button"
                class="dc-link"
                @click="
                  search = '';
                  page = 1;
                  back();
                "
              >
                清空搜索
              </button>
            </div>
          </div>
          <div v-if="pages > 1" class="db-pages">
            <button
              aria-label="上一页对象"
              :disabled="page <= 1"
              @click="
                page--;
                reset();
              "
            >
              <ChevronLeft :size="16" /></button
            ><span>{{ page }} / {{ pages }}</span
            ><button
              aria-label="下一页对象"
              :disabled="page >= pages"
              @click="
                page++;
                reset();
              "
            >
              <ChevronRight :size="16" />
            </button>
          </div>
        </div>
        <div class="db-detail">
          <button class="dc-link db-back" type="button" @click="back">
            <ArrowLeft :size="15" />返回对象列表
          </button>
          <div v-if="!pending" class="db-message">
            <Columns3 :size="27" /><b
              >选择左侧对象{{ inspect ? "，核对字段结构" : "" }}</b
            ><small>确认前，原连接保持不变</small>
          </div>
          <template v-else>
            <h3>{{ qualified(pending) }}</h3>
            <div v-if="loading" class="db-message" role="status">
              正在读取字段结构…
            </div>
            <div v-else-if="failed" class="db-message" role="alert">
              <b>{{ failed }}</b
              ><button type="button" @click="choose(pending)">重新读取</button>
            </div>
            <div v-else-if="!inspect" class="db-message">
              当前账号没有字段探查权限
            </div>
            <template v-else>
              <div class="db-summary" role="status">
                {{ columns.length }} 个字段<span
                  >销售流水同名字段 {{ matched.length }} /
                  {{ fields.length }}</span
                >
              </div>
              <div class="db-filter">
                <Search :size="15" /><input
                  type="search"
                  aria-label="搜索字段"
                  v-model="columnSearch"
                  placeholder="按字段名或说明查找"
                />
              </div>
              <div class="db-rows">
                <table aria-label="对象字段">
                  <thead>
                    <tr>
                      <th>字段名</th>
                      <th>类型</th>
                      <th>说明</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="c in result" :key="c.name">
                      <td>
                        <KeyRound
                          v-if="c.primary"
                          :size="13"
                          role="img"
                          aria-label="主键"
                        />{{ c.name }}
                      </td>
                      <td>{{ c.type }}</td>
                      <td>{{ c.description || "—" }}</td>
                    </tr>
                  </tbody>
                </table>
                <div v-if="!result.length" class="db-message">
                  没有匹配的字段
                </div>
              </div>
            </template>
          </template>
        </div>
      </div>
      <footer>
        <small>仅核对结构，保存后再进行字段映射</small
        ><button type="button" @click="dialog?.close()">取消</button
        ><button
          type="button"
          class="primary"
          :disabled="!pending || loading || !!failed"
          @click="apply"
        >
          使用此对象
        </button>
      </footer>
    </dialog>
  </div>
</template>
<style scoped>
.db-object {
  margin-bottom: 15px;
  font-size: 13px;
  min-width: 0;
}
.db-object > span {
  font-weight: 550;
}
.db-selection,
.db-browser header,
.db-browser footer,
.db-pages,
.db-summary {
  display: flex;
  align-items: center;
  gap: 10px;
}
.db-selection {
  margin-top: 7px;
}
.db-selection select {
  flex: 1;
  margin: 0;
  height: 38px;
}
.dc .db-open {
  width: 100%;
  justify-content: flex-start;
  font-weight: 400;
  min-height: 38px;
  text-align: left;
}
.db-open small {
  margin: 0 0 0 auto;
  white-space: nowrap;
}
.db-browser,
.db-selection span {
  overflow-wrap: anywhere;
}
.db-browser {
  width: min(912px, calc(100% - 40px));
  height: min(612px, calc(100dvh - 44px));
  max-height: none;
  max-width: none;
  padding: 0;
  background: var(--panel);
  color: var(--ink);
  border: 1px solid var(--edge);
  border-radius: 12px;
  box-shadow: 0 24px 80px #0e193133;
  overflow: hidden;
}
.db-browser[open] {
  display: grid;
  grid-template-rows: auto minmax(0, 1fr) auto;
}
.db-browser::backdrop {
  background: #0f1d3761;
}
.db-browser header {
  padding: 16px 22px;
  border-bottom: 1px solid var(--edge);
  justify-content: space-between;
}
.db-browser header .dc-link {
  color: var(--muted);
}
.db-browser footer {
  padding: 14px 22px;
  border-top: 1px solid var(--edge);
  justify-content: flex-end;
}
.db-browser footer small {
  margin: 0 auto 0 0;
}
.db-body {
  display: grid;
  grid-template-columns: minmax(0, 34%) minmax(0, 1fr);
  min-height: 0;
}
.db-list,
.db-detail {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: auto;
}
.db-list {
  background: var(--bg);
  border-right: 1px solid var(--edge);
  padding: 16px 12px 8px;
}
.db-detail {
  padding: 18px 22px;
}
.db-filter {
  position: relative;
}
.db-filter svg {
  position: absolute;
  top: 11px;
  left: 12px;
  color: var(--muted);
}
.dc .db-filter input[type="search"] {
  margin: 0;
  padding-left: 34px;
}
.db-count {
  margin: 12px 7px 6px;
  color: var(--muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.db-items,
.db-rows {
  min-height: 0;
  overflow: auto;
  flex: 1;
}
.dc .db-items button[aria-pressed] {
  width: 100%;
  justify-content: flex-start;
  border: 1px solid transparent;
  background: none;
  text-align: left;
  gap: 9px;
  padding: 8px;
  font-weight: 400;
}
.db-items button[aria-pressed] svg:last-child {
  margin-left: auto;
}
.dc .db-items button[aria-pressed]:hover {
  background: var(--panel);
}
.dc .db-items button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
.dc .db-items button:focus-visible {
  outline-offset: -2px;
}
.db-pages {
  justify-content: space-between;
  color: var(--muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  padding-top: 8px;
  border-top: 1px solid var(--edge);
}
.db-pages button {
  padding: 5px 9px;
  min-height: 32px;
}
.db-message {
  display: grid;
  place-items: center;
  align-content: center;
  gap: 10px;
  min-height: 130px;
  flex: 1;
  text-align: center;
  color: var(--muted);
}
.db-message svg {
  color: var(--green);
}
.db-message[role="alert"] b {
  color: var(--failure);
}
.db-detail h3 {
  font-size: 16px;
  margin: 0;
  font-weight: 600;
}
.db-summary {
  flex-wrap: wrap;
  color: var(--muted);
  margin: 4px 0 16px;
  font-size: 12px;
  gap: 4px 16px;
}
.db-rows {
  margin-top: 12px;
}
.db-rows table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  table-layout: fixed;
  font-size: 13px;
}
.db-rows tr > * {
  text-align: left;
  padding: 6px 10px;
  border-bottom: 1px solid var(--edge);
  white-space: normal;
  vertical-align: top;
}
.db-rows th {
  position: sticky;
  top: 0;
  background: var(--bg);
  font-size: 12px;
  color: var(--muted);
  font-weight: 500;
}
.db-rows tr > :first-child {
  width: 38%;
}
.db-rows td:nth-child(2),
.db-rows td:first-child {
  font-family: Consolas, monospace;
}
.db-rows td svg {
  color: var(--warning);
  margin-right: 5px;
  vertical-align: middle;
}
.dc .db-back {
  display: none;
}
@media (max-width: 700px) {
  .db-browser {
    width: calc(100% - 16px);
    height: calc(100dvh - 16px);
  }
  .db-body {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: minmax(0, 1fr);
  }
  .db-list {
    border: 0;
  }
  .db-browser[data-detail="false"] .db-detail,
  .db-browser[data-detail="true"] .db-list,
  .db-browser footer small {
    display: none;
  }
  .dc .db-back {
    display: flex;
    align-self: flex-start;
    margin-bottom: 10px;
  }
  .db-browser header,
  .db-detail,
  .db-browser footer {
    padding: 12px;
  }
  .db-rows tr > * {
    padding: 8px 4px;
  }
  .db-selection {
    flex-wrap: wrap;
  }
  .db-selection select {
    flex-basis: 140px;
  }
}
</style>
