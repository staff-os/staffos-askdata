<script setup lang="ts">
import { computed, ref } from "vue";
import { ChartNoAxesCombined } from "lucide-vue-next";
import {
  missingDependencies,
  type IndicatorOption,
  type IndicatorScope,
} from "./scopes";
const props = defineProps<{ options: IndicatorOption[] }>();
const scope = defineModel<IndicatorScope>();
const all = computed(() => scope.value?.all ?? true);
const query = ref("");
const visible = computed(() =>
  props.options.filter((o) =>
    (o.name + " " + o.code)
      .toLowerCase()
      .includes(query.value.trim().toLowerCase()),
  ),
);
const selected = computed({
  get: () => scope.value?.codes ?? [],
  set: (codes: string[]) => {
    scope.value = { all: false, codes };
  },
});
const missing = computed(
  () =>
    new Map(
      props.options.map((o) => [
        o.code,
        missingDependencies(o, selected.value, props.options),
      ]),
    ),
);
function toggle(value: boolean) {
  if (value === all.value) return;
  query.value = "";
  scope.value = { all: value, codes: [] };
}
function add() {
  selected.value = [
    ...new Set([...selected.value, ...visible.value.map((o) => o.code)]),
  ];
}
</script>
<template>
  <div class="indicator-grant">
    <h3><ChartNoAxesCombined :size="16" />指标范围</h3>
    <div class="switches">
      <button type="button" :aria-pressed="all" @click="toggle(true)">
        全部指标
      </button>
      <button type="button" :aria-pressed="!all" @click="toggle(false)">
        仅选中指标
      </button>
    </div>
    <p v-if="all">含后续新增的指标，仍受行列权限和主组织规则限制。</p>
    <template v-else>
      <p>按编码授权，同编码换版继承。新增编码需勾选，实际生效范围请看预览。</p>
      <div class="actions" v-if="options.length">
        <input
          type="search"
          aria-label="搜索授权指标"
          placeholder="搜索名称或编码"
          v-model="query"
        />
        <button type="button" :disabled="!visible.length" @click="add">
          全选结果
        </button>
        <button
          type="button"
          :disabled="!selected.length"
          @click="selected = []"
        >
          清空全部
        </button>
      </div>
      <div class="choices" v-if="visible.length">
        <label v-for="item in visible" :key="item.code" class="entry">
          <input
            type="checkbox"
            v-model="selected"
            :value="item.code"
            :aria-label="'授权指标 ' + item.name"
          />
          <span
            >{{ item.name }}
            <small>{{ item.code }} · v{{ item.version }}</small>
            <em
              v-if="
                selected.includes(item.code) && missing.get(item.code)?.length
              "
              >暂不可用，还需选中 {{ missing.get(item.code)?.join("、") }}</em
            >
            <small v-else-if="item.dependencies.length" class="deps"
              >依赖 {{ item.dependencies.join("、") }}</small
            >
          </span>
        </label>
      </div>
      <p v-else>
        {{ options.length ? "没有匹配指标" : "当前版本还没有已审批指标" }}
      </p>
      <strong aria-live="polite">{{
        selected.length
          ? "已选 " + selected.length + " / " + options.length + " 项"
          : "未选择，将禁用全部指标"
      }}</strong>
    </template>
    <p>原始度量仍可单独统计。需要保护金额等数据时，请同时隐藏对应字段。</p>
  </div>
</template>
<style scoped>
.indicator-grant {
  margin-top: 18px;
  border-top: 1px solid var(--edge);
  overflow-wrap: anywhere;
}
h3,
.actions,
.switches,
.entry {
  display: flex;
  align-items: center;
  gap: 8px;
}
h3 {
  font-size: 15px;
  margin: 18px 0 12px;
}
.switches button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  border-color: var(--accent);
}
.actions,
.switches {
  flex-wrap: wrap;
}
.actions input[type="search"] {
  margin: 0;
  min-width: 130px;
  flex: 1 1 150px;
}
.choices {
  margin: 12px 0;
  max-height: 275px;
  overflow: auto;
  border: 1px solid var(--edge);
  border-radius: 8px;
}
.entry {
  padding: 10px 12px;
  margin: 0;
  cursor: pointer;
  font-weight: 500;
}
.entry + .entry {
  border-top: 1px solid var(--edge);
}
.entry:hover,
.entry:focus-within {
  background: var(--tint);
}
.entry small {
  color: var(--muted);
  font-weight: 400;
}
.deps,
em {
  display: block;
  margin-top: 3px;
}
em {
  font-size: 13px;
  font-style: normal;
  color: #995000;
}
strong {
  font-size: 13px;
  color: var(--green);
}
@media (max-width: 600px) {
  .actions input[type="search"] {
    flex-basis: 100%;
  }
}
</style>
