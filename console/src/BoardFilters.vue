<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  SlidersHorizontal,
  ChevronRight,
  Undo2,
  X,
  Info,
} from "lucide-vue-next";
import { busy } from "./api";
import { valuesOf, valueText, type Filter } from "./dialogue";
import BoardPeriod from "./BoardPeriod.vue";
import type { Result } from "./canvas";
import BoardMulti from "./BoardMulti.vue";
import { options, type CascadeMode, type Guide } from "./canvas";

const props = defineProps<{
  mode: CascadeMode;
  previewPeriod: (period: Filter) => Promise<Result[]>;
  path: Filter[];
  controls: Record<string, string[]>;
  guides: Record<string, Guide>;
}>();
const emit = defineEmits<{
  select: [field: string, value: string | string[]];
  restore: [length: number];
  period: [filter: Filter];
  switch: [mode: CascadeMode];
}>();
const expanded = ref(false);
const editing = ref<string>();
const dates = ref(false);
const active = computed(() =>
  fields.value.find((f) => f.field === editing.value),
);
const reset = computed(() => {
  const at = props.path.findIndex((c) => c.field === editing.value);
  return at < 0 || mutual.value
    ? []
    : props.path.slice(at + 1).map((c) => c.field);
});
function apply(values: string[]) {
  if (editing.value) emit("select", editing.value, values);
  editing.value = undefined;
}
const terms = ref(new Map<string, string>());
watch(
  () => props.controls,
  () => {
    terms.value.clear();
    editing.value = undefined;
  },
);
const mutual = computed(() => props.mode === "mutual");
const fields = computed(() =>
  Object.entries(props.controls).map(([field, values]) => {
    const guide = props.guides[field];
    const current = props.path.find((c) => c.field === field);
    const selected = current?.through ? undefined : current?.value;
    const count = valuesOf(current).length;
    const missing = current?.through
      ? []
      : valuesOf(current).filter((v) => !values.includes(v));
    const shown = options(values, terms.value.get(field) || "", selected);
    const reason = guide?.full.length
      ? "已达筛选上限"
      : values.length
        ? ""
        : "无共同取值";
    return {
      field,
      values,
      selected,
      current,
      count,
      missing,
      shown,
      guide,
      reason,
    };
  }),
);
function describe(g?: Guide) {
  if (!g) return "当前授权范围";
  const items = [];
  if (g.parents.length) items.push("随" + g.parents.join("、") + "变化");
  if (g.restricted.length)
    items.push(
      "受组件「" + g.restricted.join("」「") + "」的预设或指标范围限制",
    );
  if (g.full.length)
    items.push(
      "组件「" + g.full.join("」「") + "」已有四项条件，请先移除部分条件",
    );
  return items.join(" · ") || "按当前授权范围选择";
}
</script>
<template>
  <section class="control" aria-label="全局筛选">
    <slot />
    <div class="top">
      <h3><SlidersHorizontal :size="16" />全局筛选</h3>
      <div class="modes" role="group" aria-label="联动模式">
        <button
          :disabled="busy"
          :aria-pressed="!mutual"
          @click="mutual && $emit('switch', 'path')"
        >
          逐级联动
        </button>
        <button
          :disabled="busy"
          :aria-pressed="mutual"
          @click="!mutual && $emit('switch', 'mutual')"
        >
          双向筛选
        </button>
      </div>
      <div class="actions">
        <button
          :disabled="busy || !path.length"
          @click="$emit('restore', path.length - 1)"
        >
          <Undo2 :size="14" />返回一级
        </button>
        <button
          class="link"
          :disabled="busy || !path.length"
          @click="$emit('restore', 0)"
        >
          清空联动
        </button>
      </div>
    </div>
    <div class="bar">
      <div
        v-for="item in fields"
        :key="item.field"
        class="field"
        :class="{ temporal: item.guide?.temporal }"
      >
        <div class="name">
          <b>{{ item.field }}</b
          ><small>{{ item.reason || item.values.length + " 个可选值" }}</small>
        </div>
        <input
          v-if="item.values.length > 8"
          :disabled="busy"
          type="search"
          :value="terms.get(item.field) || ''"
          :placeholder="'搜索' + item.field"
          :aria-label="'查找' + item.field"
          @input="
            terms.set(item.field, ($event.target as HTMLInputElement).value)
          "
        />
        <div class="choose">
          <select
            :disabled="busy || !item.values.length"
            :aria-label="'全局' + item.field"
            :key="
              item.current?.through
                ? 'period'
                : item.count > 1
                  ? 'multi'
                  : 'single'
            "
            :value="item.count > 1 ? '' : item.selected || ''"
            @change="
              $emit(
                'select',
                item.field,
                ($event.target as HTMLSelectElement).value,
              )
            "
          >
            <option v-if="item.current?.through" disabled value="">
              已选区间
            </option>
            <option v-else-if="item.count > 1" disabled value="">
              已选 {{ item.count }} 项
            </option>
            <option value="">全部</option>
            <option v-for="v in item.shown" :key="v" :value="v">{{ v }}</option>
          </select>
          <button
            class="multi"
            :disabled="busy || !item.values.length"
            :aria-label="'多选' + item.field"
            @click="
              dates = false;
              editing = item.field;
            "
          >
            多选
          </button>
          <button
            v-if="item.guide?.temporal"
            class="multi"
            :aria-label="'区间' + item.field"
            :aria-pressed="!!item.current?.through"
            :disabled="busy || !item.values.length"
            @click="
              dates = true;
              editing = item.field;
            "
          >
            区间
          </button>
        </div>
        <small class="missing" v-if="item.missing.length"
          >{{ item.missing.join("、") }} 暂未匹配</small
        >
        <small v-if="item.values.length && !item.shown.length"
          >没有匹配值，请更换关键词</small
        >
      </div>
    </div>
    <div v-if="path.length" class="crumbs" aria-label="当前筛选">
      <button class="link" :disabled="busy" @click="$emit('restore', 0)">
        全部数据
      </button>
      <template v-for="(c, i) in path" :key="c.field">
        <ChevronRight v-if="!mutual" :size="13" />
        <button
          :disabled="busy"
          :aria-label="mutual ? '移除' + c.field + '联动' : undefined"
          @click="
            mutual ? $emit('select', c.field, '') : $emit('restore', i + 1)
          "
        >
          {{ c.field }} · {{ valueText(c) }}<X v-if="mutual" :size="13" />
        </button>
      </template>
    </div>
    <BoardPeriod
      v-if="dates && active?.guide?.temporal"
      :calendar="{
        role: active.guide.temporal,
        earliest: active.values[0],
        latest: active.values[active.values.length - 1],
      }"
      :field="active.field"
      :current="active.current"
      :reset="reset"
      :preview="previewPeriod"
      @close="editing = undefined"
      @apply="
        (period) => {
          editing = undefined;
          emit('period', period);
        }
      "
    />
    <BoardMulti
      v-else-if="active"
      :field="active.field"
      :values="active.values"
      :current="active.current?.through ? undefined : active.current"
      :reset="reset"
      @close="editing = undefined"
      @apply="apply"
    />
    <div class="hint">
      <small>{{
        mutual
          ? "修改一项保留其余条件，点击已选条件可单独移除。"
          : "依次选择筛选条件，修改上一级会清除后续选择。"
      }}</small>
      <button
        class="link"
        :aria-expanded="expanded"
        @click="expanded = !expanded"
      >
        <Info :size="14" />筛选依据
      </button>
    </div>
    <div class="reasons" v-if="expanded">
      <div v-for="item in fields" :key="item.field">
        <b>{{ item.field }}</b
        ><span>{{ describe(item.guide) }}</span>
      </div>
      <small
        >只能选择所有组件均有匹配记录的值。没有共同取值时仍保留各组件的结果。</small
      >
    </div>
  </section>
</template>
<style scoped>
.control {
  padding: 16px 20px;
  min-width: 0;
}
.top,
.bar,
.name,
.actions,
.modes,
.crumbs,
.hint {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.top {
  gap: 14px;
}
.actions {
  margin-left: auto;
}
.control button {
  min-height: 32px;
  font-size: 13px;
  padding: 6px 10px;
}
.modes {
  border-radius: 8px;
  background: var(--bg);
  padding: 3px;
  gap: 2px;
}
.modes button {
  border: none;
  background: transparent;
  color: var(--muted);
  border-radius: 6px;
}
.modes [aria-pressed="true"] {
  box-shadow: 0 1px 4px #18283e20;
  color: var(--green);
  background: var(--panel);
  font-weight: 600;
}
.bar {
  align-items: end;
  gap: 16px;
  margin-top: 15px;
}
.field {
  width: min(240px, 100%);
  min-width: 0;
}
.field.temporal {
  width: min(300px, 100%);
}
.choose button[aria-pressed="true"] {
  background: var(--tint);
  border-color: var(--green);
}
.name,
.hint {
  justify-content: space-between;
}
.name b {
  font-size: 14px;
}
.field select,
.field input {
  width: 100%;
  margin: 6px 0 0;
  min-height: 37px;
  padding: 6px 10px;
}
.choose {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 6px;
}
.choose select {
  flex: 1;
  min-width: 0;
  margin: 0;
}
.choose .multi {
  min-height: 37px;
  color: var(--green);
  padding: 6px 9px;
  flex: none;
}
.missing {
  display: block;
  margin-top: 6px;
  overflow-wrap: anywhere;
}
.hint {
  margin-top: 8px;
}
.hint small {
  flex: 1;
}
.crumbs {
  padding-top: 12px;
  gap: 6px;
}
.crumbs button:not(.link) {
  background: var(--tint);
  color: var(--green);
  white-space: normal;
  word-break: break-word;
}
.reasons {
  background: var(--bg);
  padding: 10px 14px;
  border-radius: 8px;
  font-size: 13px;
}
.reasons div {
  display: grid;
  grid-template-columns: minmax(70px, 16%) 1fr;
  gap: 12px;
  padding: 5px 0;
}
.reasons small {
  display: block;
  margin-top: 5px;
}
@media (max-width: 750px) {
  .control {
    padding: 14px;
  }
  .top {
    gap: 8px;
  }
  .modes {
    margin-left: auto;
  }
  .actions {
    margin-left: 0;
  }
  .bar {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(125px, 1fr));
    gap: 10px;
  }
  .field.temporal {
    grid-column: 1/-1;
    width: 100%;
  }
  .field {
    width: 100%;
  }
  .name {
    gap: 3px;
  }
  .control button {
    padding: 6px 8px;
  }
  .control h3 {
    font-size: 14px;
  }
}
</style>
