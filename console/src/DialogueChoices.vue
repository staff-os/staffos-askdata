<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, computed, nextTick } from "vue";
import {
  Check,
  ChevronLeft,
  ChevronRight,
  LockKeyhole,
  Search,
  SlidersHorizontal,
  X,
} from "lucide-vue-next";
import DateRange from "./DateRange.vue";
import { api } from "./api";
import {
  changeFilter,
  filterText,
  valueText,
  summary,
  type Choices,
  type Filter,
  valuesOf,
  setValues,
  type Response,
} from "./dialogue";

const props = defineProps<{
  initialField: string;
  seed: { parent?: string; dataset: { filter: string }; text: string };
}>();
const emit = defineEmits<{
  close: [];
  answer: [data: Response];
  failed: [message: string];
}>();
const modal = ref<HTMLDialogElement>();
const result = ref<Choices>();
const title = computed(() =>
  result.value
    ? summary({ intent: { query: result.value.intent.query, filters: [] } })
    : "",
);
const keyword = ref("");
const pending = ref(false);
const changing = ref(false);
const applying = ref(false);
const list = ref<HTMLDivElement>();
const selected = computed(() => result.value?.intent.filters || []);
const current = (field: string) =>
  selected.value.find((c) => c.field === field);
const active = computed(() => result.value?.field || "");
const dirty = ref(false);
const chosen = computed(() =>
  current(active.value)?.through ? [] : valuesOf(current(active.value)),
);
type Mode = "单选" | "多选" | "排除" | "区间";
const modes = ref(new Map<string, Mode>());
const mode = computed(
  () =>
    modes.value.get(active.value) ??
    (current(active.value)?.exclude
      ? "排除"
      : chosen.value.length > 1
        ? "多选"
        : "单选"),
);
const pageValues = computed(() => [
  ...new Set([
    ...chosen.value,
    ...(result.value?.items.map((i) => i.value) ?? []),
  ]),
]);
function setMode(next: Mode) {
  const field = active.value;
  if (next !== "区间" && current(field)?.through)
    edit(changeFilter(selected.value, field));
  modes.value.set(field, next);
  if (chosen.value.length && !!current(field)?.exclude !== (next === "排除"))
    update(chosen.value);
}
function checkDates(value: string, through: string) {
  const field = active.value;
  edit([
    ...selected.value.filter((f) => f.field !== field),
    { field, value, through },
  ]);
}
function update(values: string[]) {
  void load(
    active.value,
    setValues(selected.value, active.value, values, mode.value === "排除"),
    result.value?.page,
  );
}
function toggle(value: string) {
  if (mode.value === "单选") {
    edit(changeFilter(selected.value, active.value, value));
  } else {
    update(
      chosen.value.includes(value)
        ? chosen.value.filter((v) => v !== value)
        : [...chosen.value, value],
    );
  }
}
function remove(field: string, value: string) {
  const f = current(field);
  const next = setValues(
    selected.value,
    field,
    valuesOf(f).filter((v) => v !== value),
    !!f?.exclude,
  );
  void load(
    active.value,
    next,
    field === active.value ? result.value?.page : 1,
  );
}
const atLimit = computed(
  () => selected.value.length >= 4 && !current(result.value?.field || ""),
);
let timer: number | undefined;
let serial = 0;
function stop() {
  window.clearTimeout(timer);
  serial++;
}
onMounted(() => {
  modal.value?.showModal();
  void load(props.initialField);
});
onBeforeUnmount(() => {
  stop();
  modal.value?.close();
});
function failed(e: unknown) {
  emit(
    "failed",
    e instanceof Error ? e.message : "无法核对当前数据范围，请刷新后重试",
  );
}
async function load(
  field: string,
  filters?: Filter[],
  page = 1,
  searching = false,
) {
  const scroll =
    field === active.value && page === result.value?.page && !searching
      ? list.value?.scrollTop
      : 0;
  changing.value = !searching;
  stop();
  const requestId = serial;
  pending.value = true;
  try {
    const data = await api<Choices>("ask", {
      ...props.seed,
      mode: "choices",
      criteria: { field, filters, keyword: keyword.value.trim(), page },
    });
    if (requestId !== serial) return;
    result.value = data;
    const filter = current(data.field);
    if (!modes.value.has(data.field) && filter)
      modes.value.set(
        data.field,
        filter.through
          ? "区间"
          : filter.exclude
            ? "排除"
            : filter.also?.length
              ? "多选"
              : "单选",
      );
    pending.value = false;
    await nextTick();
    if (requestId === serial && list.value) list.value.scrollTop = scroll ?? 0;
  } catch (e) {
    if (requestId === serial) failed(e);
  } finally {
    if (requestId === serial) {
      pending.value = false;
      changing.value = false;
    }
  }
}
function search() {
  stop();
  pending.value = true;
  timer = window.setTimeout(
    () => load(result.value!.field, selected.value, 1, true),
    240,
  );
}
function switchField(field: string) {
  keyword.value = "";
  void load(field, selected.value);
}
function edit(filters: Filter[]) {
  keyword.value = "";
  void load(result.value!.field, filters);
}
async function apply() {
  if (dirty.value || applying.value || pending.value || !result.value) return;
  stop();
  const requestId = serial;
  applying.value = true;
  try {
    const data = await api<Response>("ask", {
      ...props.seed,
      mode: "refine",
      criteria: { filters: selected.value },
    });
    if (requestId === serial) emit("answer", data);
  } catch (e) {
    if (requestId === serial) failed(e);
  }
}
</script>
<template>
  <dialog
    ref="modal"
    class="choices"
    aria-labelledby="choice-title"
    @cancel.prevent="!applying && emit('close')"
  >
    <header>
      <div>
        <h2 id="choice-title">
          <SlidersHorizontal :size="18" />{{
            seed.parent ? "调整筛选" : "选择筛选值"
          }}
        </h2>
        <small v-if="result">{{ title }}</small>
      </div>
      <button aria-label="关闭筛选" :disabled="applying" @click="emit('close')">
        <X :size="18" />
      </button>
    </header>
    <fieldset v-if="result" :disabled="applying">
      <div class="tags">
        <small>已选 {{ selected.length }} / 4 个维度</small>
        <span v-for="f in result.fixed" :key="f.field" title="业务术语固定条件"
          ><LockKeyhole :size="13" />{{ filterText(f) }}</span
        >
        <button
          v-for="f in selected"
          :key="f.field"
          :aria-label="'取消条件' + f.field"
          :disabled="pending || dirty"
          @click="edit(changeFilter(selected, f.field))"
        >
          {{ f.field }}
          {{
            f.through ? "" : f.exclude ? "排除" : f.also?.length ? "包含" : "="
          }}
          {{ f.also?.length ? f.also.length + 1 + " 项" : valueText(f)
          }}<X :size="14" />
        </button>
        <small v-if="!selected.length"
          >不同维度同时满足，点击已选值可取消</small
        >
        <button
          v-else
          class="link"
          :disabled="pending || dirty"
          @click="edit([])"
        >
          清空条件
        </button>
      </div>
      <div class="workspace" v-if="result.field">
        <div class="fields" aria-label="可筛选维度">
          <button
            v-for="field in result.fields"
            :key="field"
            :aria-label="'筛选字段' + field"
            :aria-pressed="result.field === field"
            :disabled="pending || dirty"
            @click="switchField(field)"
          >
            {{ field }}<Check v-if="current(field)" :size="15" />
          </button>
        </div>
        <div class="options">
          <div class="mode" role="group" aria-label="筛选方式">
            <button
              v-for="kind in ['单选', '多选', '排除'] as const"
              :key="kind"
              :aria-pressed="mode === kind"
              :disabled="
                pending || dirty || (kind === '单选' && chosen.length > 1)
              "
              @click="setMode(kind)"
            >
              {{ kind }}
            </button>
            <button
              v-if="result.calendar"
              :disabled="pending || atLimit"
              :aria-pressed="mode === '区间'"
              @click="setMode('区间')"
            >
              区间
            </button>
            <small v-if="mode !== '单选' && mode !== '区间'"
              >{{ mode === "排除" ? "已排除" : "已选" }} {{ chosen.length }} /
              20</small
            >
          </div>
          <DateRange
            v-if="mode === '区间' && result.calendar"
            :key="active"
            :calendar="result.calendar"
            :current="current(active)"
            :disabled="pending || atLimit"
            @dirty="dirty = $event"
            @check="checkDates"
          />
          <template v-else>
            <div class="picks" v-if="mode !== '单选' && chosen.length">
              <button
                v-for="v in chosen"
                :key="v"
                :disabled="pending || dirty"
                :aria-label="'移除选值' + v"
                @click="remove(result.field, v)"
              >
                {{ v }}<X :size="13" />
              </button>
            </div>
            <label class="find"
              ><Search :size="17" /><input
                type="search"
                :readonly="changing"
                aria-label="搜索筛选值"
                v-model="keyword"
                maxlength="120"
                :placeholder="'搜索' + result.field"
                @input="search"
            /></label>
            <div class="meta">
              <small>{{
                atLimit ? "已选 4 项，请先移除一项" : result.total + " 个可选值"
              }}</small>
              <button
                v-if="mode !== '单选' && !atLimit"
                class="link"
                :disabled="
                  pending ||
                  pageValues.length === chosen.length ||
                  pageValues.length > 20
                "
                @click="update(pageValues)"
              >
                {{ pageValues.length > 20 ? "本页超出上限" : "全选本页" }}
              </button>
              <small>匹配行数</small>
            </div>
            <div
              class="values"
              :class="{ many: mode !== '单选' }"
              ref="list"
              :aria-busy="pending"
            >
              <div v-if="pending" class="blank">正在更新选项…</div>
              <template v-else>
                <button
                  v-for="item in result.items"
                  :key="item.value"
                  :disabled="
                    atLimit ||
                    (mode !== '单选' &&
                      chosen.length >= 20 &&
                      !chosen.includes(item.value))
                  "
                  :aria-pressed="chosen.includes(item.value)"
                  :aria-label="'选值' + item.value"
                  @click="toggle(item.value)"
                >
                  <i><Check v-if="chosen.includes(item.value)" :size="13" /></i
                  ><span>{{ item.value }}</span
                  ><b>{{ item.rows }}</b>
                </button>
                <div v-if="!result.items.length" class="blank">
                  {{
                    keyword.trim()
                      ? "没有匹配值，请更换关键词"
                      : "当前条件下没有可选值，请调整其他筛选"
                  }}
                </div>
              </template>
            </div>
            <div class="pager" v-if="result.more || result.page > 1">
              <button
                aria-label="上一页筛选值"
                :disabled="pending || result.page === 1"
                @click="load(result.field, selected, result.page - 1)"
              >
                <ChevronLeft :size="15" />
              </button>
              <small>第 {{ result.page }} 页</small>
              <button
                aria-label="下一页筛选值"
                :disabled="pending || !result.more"
                @click="load(result.field, selected, result.page + 1)"
              >
                <ChevronRight :size="15" />
              </button></div
          ></template>
        </div>
      </div>
      <div class="blank" v-else>
        当前口径没有可调整的维度，固定条件由业务术语指定。
      </div>
    </fieldset>
    <div v-else class="blank">正在核对可用维度…</div>
    <footer>
      <div aria-live="polite">
        <b v-if="dirty">区间待核对</b
        ><b v-else-if="result && !pending">匹配 {{ result.matched }} 行</b
        ><small>仅统计授权范围内的记录</small>
      </div>
      <button :disabled="applying" @click="emit('close')">取消</button>
      <button
        class="primary"
        :disabled="pending || applying || dirty || !result?.field"
        @click="apply"
      >
        {{ applying ? "查询中…" : "应用并查询" }}
      </button>
    </footer>
  </dialog>
</template>
<style scoped>
.choices {
  width: min(760px, calc(100vw - 24px));
  max-width: none;
  max-height: calc(100dvh - 32px);
  padding: 0;
  border: 1px solid var(--edge);
  border-radius: 14px;
  background: var(--panel);
  color: var(--ink);
  box-shadow: 0 24px 70px #10205429;
  overflow: auto;
  font-variant-numeric: tabular-nums;
}
.choices::backdrop {
  background: #10234466;
}
header,
footer,
.meta,
.tags,
.pager,
.find,
.tags span {
  display: flex;
  gap: 10px;
  align-items: center;
}
header,
footer {
  padding: 16px 20px;
}
header,
.meta {
  justify-content: space-between;
}
.choices h2 {
  font-size: 18px;
  margin: 0 0 5px;
}
.choices small {
  font-size: 13px;
}
.tags {
  padding: 10px 20px;
  flex-wrap: wrap;
  gap: 8px;
  background: var(--bg);
  min-height: 52px;
}
.tags span,
.tags button {
  padding: 6px 9px;
  min-height: 30px;
  font-size: 13px;
  white-space: normal;
  overflow-wrap: anywhere;
  max-width: 100%;
}
.tags button:not(.link),
.choices button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
.tags .link {
  margin-left: auto;
}
.workspace {
  display: grid;
  grid-template-columns: minmax(0, 30%) minmax(0, 1fr);
  border-block: 1px solid var(--edge);
}
.fields {
  padding: 12px;
  border-right: 1px solid var(--edge);
  max-height: min(410px, 47dvh);
  overflow: auto;
}
.fields button,
.values button {
  border: 0;
  width: 100%;
  text-align: left;
  justify-content: space-between;
  background: transparent;
  padding: 10px 12px;
  min-height: 42px;
  white-space: normal;
  overflow-wrap: anywhere;
}
.choices button:hover:not(:disabled, :active, .primary) {
  background: var(--bg);
  color: var(--green);
}
.options {
  padding: 16px;
  min-width: 0;
}
.find {
  border: 1px solid var(--edge);
  border-radius: 7px;
  padding: 0 10px;
}
.find:focus-within {
  border-color: var(--green);
}
.find input {
  min-width: 0;
  flex: 1;
  padding: 6px 0;
  border: 0;
  background: transparent;
  box-shadow: none;
  outline: none;
  margin: 0;
}
.meta {
  padding: 12px 10px 8px;
}
.values {
  overflow: auto;
  height: min(245px, 30dvh);
}
.values button {
  justify-content: flex-start;
  gap: 10px;
}
.values button span {
  min-width: 0;
  white-space: pre-wrap;
}
.mode,
.picks {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.mode button,
.picks button,
.meta button {
  font-size: 13px;
  min-height: 30px;
  padding: 5px 10px;
}
.mode small {
  margin-left: auto;
}
.picks {
  max-height: 76px;
  overflow: auto;
}
.picks button {
  max-width: 100%;
  white-space: normal;
  overflow-wrap: anywhere;
  background: var(--bg);
}
.picks button svg {
  flex-shrink: 0;
}
.values.many i {
  border-radius: 4px;
}
.values i {
  display: grid;
  place-items: center;
  width: 16px;
  height: 16px;
  border: 1px solid var(--edge);
  border-radius: 50%;
  flex-shrink: 0;
}
.values [aria-pressed="true"] i {
  background: var(--green);
  color: white;
}
.values b {
  margin-left: auto;
  font-weight: 500;
}
.blank {
  padding: 38px 16px;
  text-align: center;
  font-size: 14px;
}
.pager {
  justify-content: end;
  margin-top: 8px;
}
.pager button,
header button {
  padding: 6px;
  min-height: 32px;
}
footer {
  position: sticky;
  bottom: 0;
  background: var(--panel);
  justify-content: end;
}
footer div {
  margin-right: auto;
  display: grid;
  gap: 4px;
}
footer b {
  color: var(--green);
}
@media (max-width: 620px) {
  .workspace {
    grid-template-columns: minmax(0, 1fr);
  }
  .fields {
    display: flex;
    padding: 8px;
    gap: 4px;
    border-right: none;
    border-bottom: 1px solid var(--edge);
  }
  .fields button {
    width: auto;
    flex-shrink: 0;
    min-height: 33px;
    max-width: 190px;
  }
  .options,
  header,
  footer,
  .tags {
    padding: 12px;
  }
  footer small {
    display: none;
  }
  footer button {
    padding: 8px;
  }
  footer {
    gap: 6px;
    font-size: 14px;
  }
  .values {
    height: min(210px, 27dvh);
  }
}
</style>
