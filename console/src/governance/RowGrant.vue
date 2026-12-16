<script setup lang="ts">
import { useConfirmation } from "../confirmation";
import { computed, ref } from "vue";
import { Plus, Trash2, ListFilter, GitBranch } from "lucide-vue-next";
import {
  rowGroups,
  rowSummary,
  validRows,
  type Rule,
  type Row,
} from "./scopes";
const confirmAction = useConfirmation();
const props = defineProps<{ options: Record<string, string[]> }>();
const rule = defineModel<Rule>({ required: true });
const groups = computed(() => rowGroups(rule.value));
const dimensions = computed(() => Object.keys(props.options));
const searches = ref<Record<string, string>>({});
const choices = (row: Row, i: number) =>
  props.options[row.field].filter((v) =>
    v.includes(searches.value[i + ":" + row.field]?.trim() || ""),
  );
function unused(group: Row[]) {
  return dimensions.value.filter((dim) => !group.some((r) => r.field === dim));
}
function add(group: Row[]) {
  const field = unused(group)[0];
  if (field) group.push({ field, values: [] });
}
function addGroup() {
  const next: Row[] = [];
  add(next);
  rule.value.alternatives = [...(rule.value.alternatives || []), next];
}
async function removeGroup(i: number) {
  if (
    !(await confirmAction(
      "移除条件组",
      "只命中第 " + (i + 1) + " 组的行，在应用这次修改后将不再开放。",
      "移除条件组",
      "warning",
    ))
  )
    return;
  const kept = groups.value.filter((_, index) => index !== i);
  rule.value.rows = kept[0];
  rule.value.alternatives = kept.slice(1);
  searches.value = {};
}
async function remove(i: number, j: number) {
  const group = groups.value[i];
  if (group.length === 1) {
    if (groups.value.length > 1) return removeGroup(i);
    if (
      !(await confirmAction(
        "移除最后一条行条件",
        "应用这次修改后，此规则将开放全部行，不再按条件限制数据范围。",
        "移除并开放全部行",
        "warning",
      ))
    )
      return;
  }
  delete searches.value[i + ":" + group[j].field];
  group.splice(j, 1);
}
function prefix(i: number) {
  return i === 0 ? "" : "第 " + (i + 1) + " 组";
}
</script>
<template>
  <div class="row-grant">
    <div class="bar">
      <h2><ListFilter :size="17" />行级权限</h2>
      <small>{{
        rule.rows.length ? groups.length + " / 8 组" : "全部行"
      }}</small>
    </div>
    <p>组内条件要同时满足，组间满足任意一组即可。多个选值取其一。</p>
    <template v-for="(group, i) in groups" :key="i">
      <div v-if="i" class="either"><span>或</span></div>
      <div class="row-group" role="group" :aria-label="'条件组 ' + (i + 1)">
        <div class="bar">
          <b>条件组 {{ i + 1 }}</b>
          <button
            type="button"
            class="link"
            :aria-label="prefix(i) + '添加条件'"
            :disabled="!unused(group).length"
            @click="add(group)"
          >
            <Plus :size="15" />添加条件
          </button>
          <button
            type="button"
            v-if="groups.length > 1"
            :aria-label="'移除第 ' + (i + 1) + ' 组'"
            @click="removeGroup(i)"
          >
            移除组
          </button>
        </div>
        <small v-if="!group.length">未设置条件，可访问全部行。</small>
        <div class="filter" v-for="(row, j) in group" :key="j">
          <div class="bar">
            <small v-if="j" class="and">且</small>
            <select
              v-model="row.field"
              :aria-label="prefix(i) + '条件维度 ' + (j + 1)"
              @change="
                row.values = [];
                searches[i + ':' + row.field] = '';
              "
            >
              <option v-for="dim in [row.field, ...unused(group)]" :key="dim">
                {{ dim }}
              </option>
            </select>
            <small>已选 {{ row.values.length }} 项</small>
            <button
              type="button"
              v-if="group.length > 1 || groups.length === 1"
              :aria-label="prefix(i) + '移除条件 ' + (j + 1)"
              @click="remove(i, j)"
            >
              <Trash2 :size="15" />
            </button>
          </div>
          <input
            v-if="options[row.field].length > 6"
            type="search"
            v-model="searches[i + ':' + row.field]"
            :aria-label="prefix(i) + '搜索' + row.field"
            placeholder="搜索选值"
          />
          <div class="options">
            <label
              v-for="v in choices(row, i)"
              :key="v"
              class="inline"
              :class="{ picked: row.values.includes(v) }"
              ><input type="checkbox" v-model="row.values" :value="v" />{{
                v
              }}</label
            >
            <small v-if="!choices(row, i).length">没有匹配的非空值</small>
          </div>
        </div>
      </div>
    </template>
    <button
      type="button"
      v-if="rule.rows.length"
      class="more"
      :disabled="groups.length >= 8 || !validRows(rule)"
      @click="addGroup"
    >
      <GitBranch :size="15" />添加条件组（或）
    </button>
    <div v-if="rule.rows.length" class="expression">
      <b>开放范围</b>
      <span>{{ rowSummary(rule) }}</span>
      <small v-if="!validRows(rule)">请为每个条件至少选择一个值。</small>
    </div>
  </div>
</template>
<style scoped>
.row-grant {
  margin-top: 18px;
  border-top: var(--rule);
  padding-top: 18px;
  min-width: 0;
  overflow-wrap: anywhere;
}
.bar,
.options {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.bar h2 {
  margin: 0;
}
.bar b,
.bar h2 {
  margin-right: auto;
}
.bar button {
  padding: 6px 9px;
  font-size: 13px;
}
.bar select {
  min-width: 95px;
  flex: 1;
  width: auto;
  margin: 0;
  padding: 6px 10px;
}
.row-group {
  border: 1px solid var(--edge);
  padding: 12px;
  border-radius: 8px;
  background: var(--panel);
}
.row-group > small {
  display: block;
  margin-top: 10px;
}
.filter {
  border-top: var(--rule);
  margin-top: 10px;
  padding-top: 10px;
}
.options {
  max-height: 156px;
  overflow: auto;
  margin-top: 10px;
}
.options .inline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: inherit;
  cursor: pointer;
  font-size: 13px;
  margin: 0;
  font-weight: 400;
  padding: 6px 9px;
  border: 1px solid var(--edge);
  border-radius: 6px;
}
.options .inline.picked,
.and,
.expression,
.either span {
  background: var(--tint);
  color: var(--green);
}
.options input {
  margin: 0;
  flex: none;
  accent-color: var(--green);
}
.either {
  display: flex;
  justify-content: center;
  position: relative;
  padding: 6px 0;
}
.either:before {
  position: absolute;
  content: "";
  height: 100%;
  top: 0;
  border-left: 1px solid var(--edge);
}
.either span,
.and {
  position: relative;
  border-radius: 5px;
  font-size: 13px;
  padding: 3px 7px;
}
.more {
  margin-top: 12px;
  color: var(--green);
  width: 100%;
  border-style: dashed;
}
.expression {
  font-size: 13px;
  margin-top: 12px;
  display: grid;
  gap: 4px;
  padding: 10px;
  border-radius: 6px;
  line-height: 1.65;
}
</style>
