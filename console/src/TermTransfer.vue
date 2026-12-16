<script setup lang="ts">
import { askDiscard } from "./leave";
import { ref, computed, watch } from "vue";
import {
  ArrowLeft,
  ArrowRight,
  ArrowRightLeft,
  ListChecks,
} from "lucide-vue-next";
import { api, error, run } from "./api";
import { type ModelField } from "./datasets";
import { slots, rule, type Book, type Term } from "./vocabulary";
import {
  matches,
  describe,
  references,
  type TransferReport,
} from "./termTransfer";
import TermTrials from "./TermTrials.vue";
const props = defineProps<{
  source: Book;
  version: number;
  from: number;
  previous: ModelField[];
  fields: ModelField[];
  options: Record<string, string[]>;
  url: string;
}>();
const emit = defineEmits<{ close: []; apply: [terms: Term[]] }>();
const pairs = ref(matches(props.source.terms, props.previous, props.fields));
const rows = ref(
  props.source.terms.map((term, i) => ({
    term,
    i,
    selected: true,
    values: slots(term).map((c) => c.value),
  })),
);
const selected = computed(() => rows.value.filter((r) => r.selected));
const report = ref<TransferReport>();
const onlyIssues = ref(false);
const dirty = ref(false);
const mapping = computed(() =>
  Object.fromEntries(pairs.value.map((p) => [p.field.label, p.target])),
);
const body = computed(() => ({
  version: props.version,
  source: props.source.id,
  mapping: mapping.value,
  picks: selected.value.map((r) => ({ name: r.term.name, values: r.values })),
}));
const issues = computed(() => {
  const map = new Map<string, string>();
  for (const r of selected.value) {
    const missing = references(r.term).find((k) => !mapping.value[k]);
    const issue = missing
      ? "请匹配「" + missing + "」"
      : r.values.some((v) => !v.trim())
        ? "请补全条件值"
        : Object.entries(report.value?.issues ?? {}).find(
            ([name]) => name === r.term.name,
          )?.[1];
    if (issue) map.set(r.term.name, issue);
  }
  return map;
});
const shown = computed(() =>
  rows.value.filter((r) => !onlyIssues.value || issues.value.has(r.term.name)),
);
watch(
  [rows, pairs],
  () => {
    dirty.value = true;
    report.value = undefined;
    onlyIssues.value = false;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
function verify() {
  report.value = undefined;
  run(async () => {
    report.value = await api<TransferReport>(
      props.url + "&scope=transfer",
      body.value,
    );
  });
}
function canLeave() {
  return (
    !dirty.value ||
    askDiscard("词典匹配", "离开后，本次字段匹配和条件调整将丢失。")
  );
}
defineExpose({ canLeave });
async function close() {
  if (await canLeave()) {
    error.value = "";
    emit("close");
  }
}
</script>
<template>
  <section class="continuation">
    <div class="dsbar">
      <h2><ArrowRightLeft :size="18" />核对旧版词典</h2>
      <button class="link" @click="close">
        <ArrowLeft :size="15" />返回词典
      </button>
    </div>
    <section class="sheet">
      <div class="dsbar">
        <h3>字段对照</h3>
        <small
          >数据集 v{{ from }} · 第 {{ source.version }} 版词典　→　数据集 v{{
            version
          }}</small
        >
      </div>
      <p>
        同名同角色且聚合一致的字段已预选。请核对数据来源与口径，修改一次会同步更新所有引用。
      </p>
      <div v-for="p in pairs" :key="p.field.label" class="pair">
        <div>
          <strong>{{ p.field.label }}</strong
          ><small>{{ describe(p.field) }} · {{ p.count }} 处引用</small>
        </div>
        <ArrowRight :size="16" />
        <select :aria-label="'匹配字段 ' + p.field.label" v-model="p.target">
          <option value="">
            {{ p.choices.length ? "选择本版字段" : "无同角色字段" }}
          </option>
          <option v-for="f in p.choices" :key="f.label" :value="f.label">
            {{ f.label }} · {{ describe(f) }}
          </option>
        </select>
        <small :class="{ attention: !p.target }">{{
          !p.target
            ? p.issue || "待匹配"
            : p.target === p.field.label && !p.issue
              ? "同名匹配"
              : "已手动匹配"
        }}</small>
      </div>
    </section>
    <section class="sheet">
      <div class="dsbar">
        <h3>术语与固定条件</h3>
        <button
          v-if="issues.size"
          :aria-pressed="onlyIssues"
          @click="onlyIssues = !onlyIssues"
        >
          {{ onlyIssues ? "显示全部" : "只看待修正" }} · {{ issues.size }}
        </button>
      </div>
      <p>取消勾选可跳过本次续接。建议值最多列出 100 个，也可直接输入完整值。</p>
      <article
        v-for="r in shown"
        :key="r.term.name"
        :class="{ skip: !r.selected }"
      >
        <div>
          <label
            ><input
              type="checkbox"
              v-model="r.selected"
              :aria-label="'续接 ' + r.term.name"
            />{{ r.term.name }}</label
          >
          <small>{{ r.term.domain }} / {{ r.term.objectName }}</small>
        </div>
        <div>
          <small>原　{{ rule(r.term) }}</small
          ><strong>新　{{ mapping[r.term.field] || "待匹配" }}</strong>
          <div class="values" v-if="r.values.length">
            <label v-for="(c, j) in slots(r.term)" :key="j"
              >{{ c.extra ? "或 · " : "" }}{{ mapping[c.field] || c.field }}
              <input
                v-model="r.values[j]"
                :disabled="!r.selected || !mapping[c.field]"
                :aria-label="r.term.name + ' 条件值 ' + (j + 1)"
                :list="'suggest-' + r.i + '-' + j"
                maxlength="120" />
              <datalist :id="'suggest-' + r.i + '-' + j">
                <option
                  v-for="v in options[mapping[c.field]]"
                  :key="v"
                  :value="v"
                /></datalist
            ></label>
          </div>
          <div v-if="issues.has(r.term.name)" class="attention">
            {{ issues.get(r.term.name) }}
          </div>
        </div>
      </article>
    </section>
    <TermTrials v-if="report?.examples.length" :trials="report.examples" />
    <div class="dsfoot">
      <div aria-live="polite">
        <strong
          >已选 {{ selected.length }} 条 · 跳过
          {{ rows.length - selected.length }} 条</strong
        ><small>{{
          issues.size
            ? "待修正 " + issues.size + " 条"
            : report
              ? "核验通过，载入后仍须试问和复核"
              : "核验使用新版数据，不会自动发布"
        }}</small>
      </div>
      <button
        v-if="report?.terms.length"
        class="primary"
        @click="emit('apply', report.terms)"
      >
        载入编辑区 <ArrowRight :size="15" />
      </button>
      <button
        v-else
        class="primary"
        :disabled="!selected.length || !!issues.size"
        @click="verify"
      >
        <ListChecks :size="16" />核验所选术语
      </button>
    </div>
  </section>
</template>
<style scoped>
.continuation {
  max-width: 1050px;
  margin: auto;
}
.sheet,
.dsfoot {
  border: 1px solid var(--edge);
  border-radius: 10px;
  background: var(--panel);
  padding: 18px 22px;
  margin-bottom: 16px;
}
.sheet p {
  color: var(--muted);
  font-size: 13px;
  margin: 0 0 12px;
}
.pair,
article {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 20px minmax(0, 1.4fr) minmax(
      120px,
      0.7fr
    );
  align-items: center;
  gap: 14px;
  border-top: 1px solid var(--edge);
  padding: 13px 0;
  font-size: 14px;
}
article {
  grid-template-columns: minmax(0, 1fr) minmax(0, 2fr);
  align-items: start;
}
small {
  display: block;
  line-height: 1.7;
}
.attention {
  color: #ad411c;
  margin-top: 4px;
}
:root[data-theme="dark"] .attention {
  color: #ffad87;
}
.continuation label {
  margin: 0;
}
article > div:first-child label {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
}
article input[type="checkbox"] {
  margin: 0;
  flex: none;
  width: 16px;
  height: 16px;
  accent-color: var(--green);
}
.values {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(180px, 100%), 1fr));
  gap: 10px;
  margin-top: 8px;
}
.values label {
  font-size: 13px;
}
.continuation select,
.values input {
  width: 100%;
  min-width: 0;
  margin: 0;
}
.skip {
  color: var(--muted);
}
.dsfoot {
  position: sticky;
  bottom: 0;
  z-index: 1;
  gap: 10px;
  padding: 13px 18px;
}
@media (max-width: 720px) {
  .sheet,
  .dsfoot {
    padding: 13px;
  }
  .pair,
  article {
    grid-template-columns: minmax(0, 1fr);
    gap: 7px;
  }
  .pair svg {
    display: none;
  }
  .dsfoot button {
    width: 100%;
  }
}
</style>
