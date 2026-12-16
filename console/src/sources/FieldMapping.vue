<script setup lang="ts">
import { askDiscard } from "../leave";
import { computed, ref } from "vue";
import {
  Check,
  ListFilter,
  WandSparkles,
  FileClock,
  Save,
} from "lucide-vue-next";
import { api, run } from "../api";
import { names, time, type Column, type Source } from "./model";
import {
  guidance,
  issue,
  suggest,
  restore,
  type Choices,
  type MappingDraft,
} from "./mapping";

const props = defineProps<{
  fields: Column[];
  keys: string[];
  source: Source;
  file: string;
  canSave: boolean;
}>();
const mapping = defineModel<Choices>({ required: true });
const draft = defineModel<MappingDraft>("draft");
const emit = defineEmits<{ saved: [] }>();
const only = ref(false);
const note = ref("");
const matches = computed(() =>
  suggest(props.keys, props.fields, mapping.value),
);
const proposed = computed(() => Object.keys(matches.value.unique).length);
const selected = computed(() =>
  Object.fromEntries(Object.entries(mapping.value).filter(([, v]) => v)),
);
const pending = computed(() =>
  props.keys.filter((k) => issue(k, mapping.value)),
);
const blocked = computed(
  () =>
    !Object.keys(selected.value).length ||
    Object.keys(selected.value).some((k) => issue(k, mapping.value)),
);
const visible = computed(() => (only.value ? pending.value : props.keys));
function fill() {
  const n = proposed.value;
  mapping.value = { ...mapping.value, ...matches.value.unique };
  note.value = "已应用 " + n + " 项建议，请核实单位与业务含义。";
}
async function loadDraft() {
  if (!draft.value) return;
  const { mapping: values, changed } = restore(
    props.keys,
    props.fields,
    draft.value,
  );
  if (
    props.keys.some(
      (k) => mapping.value[k] && mapping.value[k] !== values[k],
    ) &&
    !(await askDiscard(
      "字段映射",
      "载入草稿将替换当前字段选择。已保存的连接不受影响。",
      "替换并载入草稿",
    ))
  )
    return;
  mapping.value = values;
  only.value = false;
  note.value = changed.length
    ? "以下列已缺失或类型改变，请重新选择：" + changed.join("、")
    : "已载入草稿，请核对待处理字段。";
}
async function save() {
  draft.value = await api<MappingDraft>("sources", {
    id: props.source.id,
    revision: props.source.revision,
    paused: false,
    intervalMinutes: props.source.intervalMinutes,
    action: "mapping",
    draft: {
      token: draft.value?.token,
      file: props.file || null,
      mapping: selected.value,
    },
  });
  note.value = "草稿已保存，可返回列表稍后接着映射。";
  emit("saved");
}
</script>
<template>
  <div class="field-plan">
    <div class="tools">
      <button type="button" :aria-pressed="only" @click="only = !only">
        <ListFilter :size="15" />仅看待处理 ({{ pending.length }})
      </button>
      <button v-if="proposed" type="button" @click="fill">
        <WandSparkles :size="15" />应用 {{ proposed }} 项建议
      </button>
      <span class="spacer"></span>
      <template v-if="draft"
        ><small
          ><FileClock :size="14" /> {{ time(draft.savedAt) }} · 已存
          {{ Object.keys(draft.mapping).length }} 项</small
        >
        <button type="button" @click="loadDraft">载入草稿</button></template
      >
      <button
        v-if="canSave"
        type="button"
        :disabled="blocked"
        @click="run(save)"
      >
        <Save :size="15" />保存映射草稿
      </button>
    </div>
    <p role="status" class="notice">
      {{
        note ||
        "草稿供同租户的连接维护人员续接。只保存字段对应关系，不改变已发布数据。"
      }}
    </p>
    <table class="dc-table">
      <thead>
        <tr>
          <th>标准字段 / 要求</th>
          <th>来源列</th>
          <th>来源类型</th>
          <th>核对与建议</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="k in visible" :key="k">
          <td>
            <b>{{ names[k] }}</b> <code>{{ k }}</code
            ><small>{{ guidance[k] }}</small>
          </td>
          <td>
            <select
              :aria-label="names[k] + '来源列'"
              v-model="mapping[k]"
              @change="note = ''"
            >
              <option value="">选择来源列</option>
              <option v-for="c in fields" :key="c.name" :value="c.name">
                {{ c.name }}{{ c.primary ? " · 主键" : ""
                }}{{ c.description ? " · " + c.description : "" }}
              </option>
            </select>
          </td>
          <td>{{ fields.find((c) => c.name === mapping[k])?.type || "—" }}</td>
          <td>
            <div v-if="matches.choices[k].length" class="suggestions">
              <small>{{ matches.unique[k] ? "建议" : "请选择" }} </small>
              <button
                v-for="name in matches.choices[k]"
                type="button"
                :key="name"
                class="dc-link"
                :aria-label="'采用' + names[k] + '建议 ' + name"
                @click="
                  mapping[k] = name;
                  note = '';
                "
              >
                {{ name }}
              </button>
            </div>
            <span class="warning" v-else-if="issue(k, mapping)">{{
              issue(k, mapping)
            }}</span>
            <span v-else class="matched"><Check :size="14" />已匹配</span>
          </td>
        </tr>
      </tbody>
    </table>
    <p v-if="!visible.length" class="complete">
      已全部匹配，可进入独立对账。<button class="dc-link" @click="only = false">
        查看全部字段
      </button>
    </p>
  </div>
</template>
<style scoped>
.tools,
.tools small,
.matched,
.suggestions,
.complete {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.tools {
  padding: 12px 22px;
  border-top: 1px solid var(--edge);
}
.spacer {
  flex: 1;
}
.tools button[aria-pressed="true"] {
  color: #2648cd;
  background: #eef3ff;
  border-color: #b8c7fe;
}
.field-plan .notice {
  margin: 0;
  padding: 0 22px 12px;
  font-size: 13px;
  color: var(--muted);
}
.field-plan table {
  width: 100%;
  table-layout: fixed;
}
.field-plan td {
  padding-block: 9px;
  overflow-wrap: anywhere;
  white-space: normal;
}
.field-plan :is(th, td):first-child {
  width: 31%;
}
.field-plan :is(th, td):nth-child(2) {
  width: 30%;
}
.field-plan :is(th, td):nth-child(3) {
  width: 15%;
}
.field-plan select {
  width: 100%;
  min-width: 0;
}
.field-plan code {
  font-size: 12px;
  color: var(--muted);
}
.matched {
  color: #06715b;
}
.warning {
  color: #9b440c;
}
.suggestions button {
  overflow-wrap: anywhere;
  white-space: normal;
  text-align: left;
}
.complete {
  justify-content: center;
  padding: 16px;
}
@media (max-width: 820px) {
  .tools {
    padding: 12px;
  }
  .spacer {
    display: none;
  }
  .field-plan thead {
    display: none;
  }
  .field-plan :is(table, tbody) {
    display: block;
  }
  .field-plan tr {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(0, 1.1fr);
    padding: 12px;
    border-top: 1px solid var(--edge);
    gap: 6px;
  }
  .field-plan tr td:nth-child(n) {
    display: block;
    width: auto;
    padding: 0;
    border: none;
    min-width: 0;
  }
  .field-plan tr td:nth-child(-n + 2) {
    grid-column: 1/-1;
  }
}
</style>
