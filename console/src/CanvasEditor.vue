<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ArrowUp,
  ArrowDown,
  Trash2,
  Plus,
  Eye,
  Save,
  Send,
  Search,
  PanelTop,
  GripVertical,
} from "lucide-vue-next";
import {
  charts,
  axes,
  tile,
  validLimit,
  type Editor,
  type Draft,
  type Output,
} from "./canvas";
import { summary, type Turn } from "./dialogue";
import type { Choice } from "./datasets";
import DrillEditor from "./DrillEditor.vue";
import { drillIssue, steps } from "./drill";
import { busy } from "./api";
import { time } from "./sources/model";
const props = defineProps<{
  dataset: Choice;
  items: Turn[];
  publish: boolean;
  preview?: Output;
}>();
const draft = defineModel<Draft>({ required: true });
const emit = defineEmits<{
  preview: [];
  save: [shared: boolean];
  cancel: [];
  invalidate: [];
}>();
const search = ref("");
const history = computed(() =>
  props.items.filter((t) => summary(t).includes(search.value.trim())),
);
const widgets = computed(() => draft.value.widgets);
const common = computed(() => axes(props.dataset, widgets.value));
const ready = computed(
  () =>
    !!draft.value.title.trim() &&
    !!widgets.value.length &&
    widgets.value.every(
      (w) =>
        !!w.title.trim() &&
        validLimit(w.display?.limit) &&
        !drillIssue(w, common.value),
    ),
);
function setOrder(w: Editor, event: Event) {
  const order = (event.target as HTMLSelectElement).value;
  w.display =
    order === "asc" || order === "desc" ? { ...w.display, order } : undefined;
}
function setRange(w: Editor, event: Event) {
  if (w.display)
    w.display.limit =
      (event.target as HTMLSelectElement).value === "first" ? 5 : undefined;
}
function reorder(i: number, j: number) {
  const [item] = widgets.value.splice(i, 1);
  widgets.value.splice(j, 0, item);
}
const grab = ref<number>();
function drop(i: number) {
  if (grab.value !== undefined) reorder(grab.value, i);
  grab.value = undefined;
}
watch(draft, () => emit("invalidate"), { deep: true });
</script>
<template>
  <fieldset :disabled="busy" class="studio">
    <div class="bar">
      <h2>
        <PanelTop :size="18" />{{ draft.base ? "编辑新版本" : "新建看板" }}
      </h2>
      <button @click="emit('cancel')">取消编辑</button>
      <button :disabled="!ready" @click="emit('preview')">
        <Eye :size="15" />预览看板
      </button>
      <button
        :class="{ primary: !publish }"
        :disabled="!ready || !preview"
        @click="emit('save', false)"
      >
        <Save :size="15" />保存私有版
      </button>
      <button
        class="primary"
        v-if="publish"
        :disabled="!ready || !preview"
        @click="emit('save', true)"
      >
        <Send :size="15" />提交共享
      </button>
    </div>
    <div class="workbench">
      <section class="library">
        <div class="bar">
          <h3>我的问数步骤</h3>
          <small>最近 24 小时</small>
        </div>
        <label class="find"
          ><Search :size="15" /><input
            type="search"
            v-model="search"
            aria-label="搜索问数步骤"
            placeholder="按度量、分组或条件查找"
        /></label>
        <p v-if="!history.length">没有匹配的步骤。请先在当前数据集问数。</p>
        <div class="steps-list">
          <button
            v-for="t in history"
            :key="t.id"
            :disabled="widgets.length >= 8"
            @click="widgets.push(tile(t))"
            :aria-label="'添加' + summary(t)"
          >
            <span
              >{{ summary(t) }}<small>{{ time(t.time) }}</small></span
            ><Plus :size="16" />
          </button>
        </div>
      </section>
      <section class="layout">
        <label
          >看板名称<input
            aria-label="看板名称"
            v-model="draft.title"
            maxlength="50"
            placeholder="例如，仓库库存与货值分布"
        /></label>
        <div class="bar">
          <h3>组件布局</h3>
          <small>{{ widgets.length }} / 8 · 拖动或用箭头排序</small>
        </div>
        <p v-if="!widgets.length">选择一条问数步骤添加到画布。</p>
        <div
          class="tile-editor"
          v-for="(w, i) in widgets"
          :key="i"
          @dragover.prevent
          @drop.prevent="drop(i)"
        >
          <div class="bar">
            <b
              draggable="true"
              @dragstart="grab = i"
              @dragend="grab = undefined"
              ><GripVertical :size="15" />{{ i + 1 }} ·
              {{ summary({ intent: w.intent }) }}</b
            >
            <button
              :aria-label="'上移组件' + (i + 1)"
              :disabled="i === 0"
              @click="reorder(i, i - 1)"
            >
              <ArrowUp :size="15" />
            </button>
            <button
              :aria-label="'下移组件' + (i + 1)"
              :disabled="i === widgets.length - 1"
              @click="reorder(i, i + 1)"
            >
              <ArrowDown :size="15" />
            </button>
            <button
              :aria-label="'移除组件' + (i + 1)"
              @click="widgets.splice(i, 1)"
            >
              <Trash2 :size="15" />
            </button>
          </div>
          <div class="options">
            <label
              >组件标题<input
                :aria-label="'组件标题' + (i + 1)"
                v-model="w.title"
                maxlength="50"
            /></label>
            <label
              >展示类型<select
                :aria-label="'展示类型' + (i + 1)"
                v-model="w.chart"
                @change="
                  if (w.chart === 'card') {
                    w.drill = '';
                    w.levels = undefined;
                    w.display = undefined;
                  }
                "
              >
                <option
                  v-for="(label, key) in charts"
                  :key="key"
                  :value="key"
                  :disabled="key !== 'card' && !w.intent.query.group"
                >
                  {{ label }}
                </option>
              </select></label
            >
            <label
              >组件宽度<select
                :aria-label="'组件宽度' + (i + 1)"
                v-model="w.width"
              >
                <option :value="4">三分之一</option>
                <option :value="6">半行</option>
                <option :value="8">三分之二</option>
                <option :value="12">整行</option>
              </select></label
            >
            <label
              >下钻维度<select
                :aria-label="'下钻维度' + (i + 1)"
                v-model="w.drill"
                @change="if (!w.drill) w.levels = undefined;"
                :disabled="w.chart === 'card'"
              >
                <option value="">不下钻</option>
                <option
                  v-for="field in common.filter(
                    (x) =>
                      x !== w.intent.query.group &&
                      x !== w.intent.query.column &&
                      !w.levels?.includes(x) &&
                      common.includes(w.intent.query.group),
                  )"
                  :key="field"
                >
                  {{ field }}
                </option>
              </select></label
            >
          </div>
          <DrillEditor
            v-if="steps(w).length"
            v-model="widgets[i]"
            :index="i + 1"
            :common="common"
          />
          <div v-if="w.chart !== 'card'" class="options ranking">
            <label
              >分组排序<select
                :aria-label="'分组排序' + (i + 1)"
                :value="w.display?.order ?? 'original'"
                @change="setOrder(w, $event)"
              >
                <option value="original">原始顺序</option>
                <option value="desc">数值降序</option>
                <option value="asc">数值升序</option>
              </select></label
            >
            <template v-if="w.display">
              <label
                >展示范围<select
                  :aria-label="'展示范围' + (i + 1)"
                  :value="w.display.limit == null ? 'all' : 'first'"
                  @change="setRange(w, $event)"
                >
                  <option value="all">全部分组</option>
                  <option value="first">前 N 组</option>
                </select></label
              >
              <label v-if="w.display.limit != null"
                >展示组数<input
                  :aria-label="'展示组数' + (i + 1)"
                  :aria-invalid="!validLimit(w.display.limit)"
                  type="number"
                  min="1"
                  max="100"
                  step="1"
                  required
                  v-model.number="w.display.limit"
              /></label>
            </template>
            <small
              role="alert"
              class="invalid"
              v-if="!validLimit(w.display?.limit)"
              >请输入 1 到 100 的整数</small
            >
            <small v-else-if="w.display"
              >{{
                w.display.order === "asc" ? "最小值在前" : "最大值在前"
              }}，空值排最后。汇总包含全部分组。</small
            >
            <small v-else>保留查询顺序，展示全部分组。</small>
          </div>
        </div>
        <small
          >共同联动维度为{{
            common.join("、") || "无"
          }}。修改后请重新预览。共享前请检查标题中是否含敏感信息。</small
        >
      </section>
    </div>
  </fieldset>
</template>
<style scoped>
.bar,
.bar b,
.find {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.bar h2,
.bar h3,
.bar b {
  margin-right: auto;
}
.bar b {
  font-size: 14px;
  cursor: grab;
  flex: 1;
  min-width: 96px;
}
.workbench {
  display: grid;
  grid-template-columns: minmax(230px, 26%) minmax(0, 1fr);
  gap: 16px;
  margin-top: 14px;
}
.workbench section {
  padding: 18px;
  margin: 0;
  min-width: 0;
}
.find {
  position: relative;
  margin: 12px 0;
}
.find svg {
  position: absolute;
  left: 10px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--muted);
}
.find input {
  padding-left: 32px;
  margin: 0;
}
.steps-list {
  overflow: auto;
  max-height: 480px;
}
.steps-list button {
  justify-content: space-between;
  width: 100%;
  text-align: left;
  padding: 12px 6px;
  border-radius: 0;
  border-width: 0 0 1px;
  white-space: normal;
  font-size: 14px;
}
.steps-list button:hover {
  background: var(--tint);
}
.steps-list small {
  display: block;
  margin-top: 5px;
}
.steps-list svg {
  flex: none;
  color: var(--green);
}
.tile-editor {
  background: var(--bg);
  border: 1px solid var(--edge);
  padding: 12px;
  border-radius: 8px;
  margin: 10px 0;
}
.tile-editor button {
  min-height: 28px;
  padding: 5px;
}
.options {
  display: grid;
  grid-template-columns: minmax(112px, 1.5fr) repeat(3, minmax(105px, 1fr));
  gap: 10px;
  margin-top: 8px;
}
.options label {
  font-size: 13px;
  color: var(--muted);
  margin: 0;
  min-width: 0;
}
.options select,
.options input {
  font-size: 14px;
  padding: 7px 8px;
  min-width: 0;
}
.ranking {
  grid-template-columns:
    minmax(112px, 1.5fr) repeat(2, minmax(105px, 1fr))
    minmax(132px, 1.4fr);
  align-items: center;
  border-top: 1px solid var(--edge);
  margin-top: 14px;
  padding-top: 10px;
}
.ranking label {
  align-self: start;
}
.ranking small {
  line-height: 1.6;
}
@media (min-width: 1201px) {
  .ranking small:nth-child(2) {
    grid-column: 2/-1;
  }
  .ranking small:nth-child(3) {
    grid-column: 3/-1;
  }
}
.invalid {
  color: var(--danger, #b42318);
}
.warning {
  color: var(--green);
  display: block;
  margin-top: 6px;
}
@media (max-width: 1200px) {
  .options {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 900px) {
  .workbench {
    grid-template-columns: 1fr;
  }
  .steps-list {
    max-height: 175px;
  }
  .workbench section {
    padding: 12px;
  }
}
</style>
