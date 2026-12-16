<script setup lang="ts">
import { computed, ref } from "vue";
import {
  ArrowLeft,
  Check,
  Download,
  FileCheck2,
  LibraryBig,
  RefreshCw,
} from "lucide-vue-next";
import { api, busy, error, run } from "./api";
import TermGuide from "./TermGuide.vue";
import LocalFile from "./sources/LocalFile.vue";
import { rule, type Term } from "./vocabulary";
import type { ModelField } from "./datasets";
import { type Report, type Line, edited, status, template } from "./termImport";
const props = defineProps<{
  url: string;
  fields: ModelField[];
  form: {
    terms: Term[];
    version: number;
    base: string;
    revision: string;
    question: string;
    stamp: string;
  };
}>();
const emit = defineEmits<{ back: []; apply: [terms: Term[], focus: string] }>();
const file = ref(""),
  name = ref(""),
  report = ref<Report>(),
  selected = ref<number[]>([]),
  filter = ref("全部");
const lines = computed(() => report.value?.lines ?? []);
const dirty = computed(() => edited(lines.value, selected.value));
const blocked = computed(() => lines.value.filter((l) => l.issue).length);
const changes = computed(
  () => lines.value.filter((l) => l.previous && !l.same).length,
);
const shown = computed(() =>
  lines.value.filter(
    (l) =>
      filter.value === "全部" ||
      (filter.value === "需修正" && l.issue) ||
      (filter.value === "同名修改" && l.previous && !l.same),
  ),
);
const choices = computed(
  () =>
    [
      ["全部", lines.value.length],
      ["需修正", blocked.value],
      ["同名修改", changes.value],
    ] as const,
);
const usable = (line: Line) => !line.same && (!line.issue || line.included);
const ready = computed(
  () =>
    report.value &&
    !report.value.problem &&
    !dirty.value &&
    selected.value.length > 0,
);
async function inspect(initial = false, apply = false) {
  const input = {
    file: file.value,
    form: props.form,
    selected: initial ? undefined : selected.value,
  };
  const data = await api<Report>(props.url + "&scope=import", input);
  report.value = data;
  selected.value = data.lines.filter((l) => l.included).map((l) => l.number);
  filter.value = "全部";
  if (apply && !data.problem && data.terms.length)
    emit("apply", data.terms, data.lines.find((l) => l.included)!.name);
}
async function receive(value: string, label: string) {
  file.value = value;
  name.value = label;
  report.value = undefined;
  selected.value = [];
  filter.value = "全部";
  if (value) await inspect(true);
}
function back() {
  error.value = "";
  emit("back");
}
</script>
<template>
  <div class="term-import">
    <div class="dsbar">
      <button @click="back"><ArrowLeft :size="15" />返回编辑</button>
      <button @click="template"><Download :size="15" />下载词典模板</button>
    </div>
    <section class="prepare">
      <div>
        <h2><LibraryBig :size="18" />批量导入术语</h2>
        <p>
          编辑区已有 {{ form.terms.length }} 条。每版最多 48
          条，未列出的术语会保留。
        </p>
        <LocalFile
          label="选择词典文件"
          :receive="receive"
          :current="name"
          :compact="!!report"
          :disabled="busy"
        />
      </div>
      <div class="guide">
        <b>按本版公开字段填写</b>
        <div class="available">
          <span v-for="f of fields" :key="f.label"
            ><small>{{ f.role === "number" ? "度量" : "维度" }}</small
            >{{ f.label }}</span
          >
        </div>
        <p>
          术语、业务域、业务对象、绑定字段、业务释义必填。同义词用分号隔开。度量可附加
          1 至 4
          组条件，按序填写字段和值。每组首值填在条件值列，其他可选值填入对应附加值列，用分号隔开。同组任一值生效，不同组须同时满足。负责人、示例问法、反例三列可一起省略以保留原说明，三列全空会清除原说明。
        </p>
        <small>上传后只核对所选内容。应用后还需试问并提交复核。</small>
      </div>
    </section>
    <section v-if="report" class="review">
      <div class="dsbar">
        <h2><FileCheck2 :size="18" />核对导入内容</h2>
        <div class="filters">
          <button
            v-for="[k, n] in choices"
            :key="k"
            :aria-pressed="filter === k"
            @click="filter = k"
          >
            {{ k }} {{ n }}
          </button>
        </div>
      </div>
      <p>按术语名称匹配。同名修改须手动勾选。记录号从标题后的第 2 条开始。</p>
      <div
        role="status"
        :class="['summary', { warn: dirty || report.problem }]"
      >
        {{
          dirty
            ? "选择已变更，请重新核对整版词典。"
            : report.problem ||
              "已核对 " +
                selected.length +
                " 条，合并后共 " +
                report.terms.length +
                " 条。"
        }}
        <span v-if="!dirty && blocked"
          >有 {{ blocked }} 条需修正。未勾选的记录将跳过。</span
        >
      </div>
      <div class="records">
        <article
          v-for="line in shown"
          :key="line.number"
          :class="{
            invalid: line.issue,
            picked: selected.includes(line.number),
          }"
        >
          <label
            ><input
              type="checkbox"
              v-model="selected"
              :value="line.number"
              :disabled="!usable(line) || busy"
              :aria-label="'导入第 ' + line.number + ' 条'"
            />第 {{ line.number }} 条</label
          >
          <div class="identity">
            <strong>{{ line.name || "未填术语" }}</strong
            ><small
              >{{ line.term?.domain }} · {{ line.term?.objectName }}</small
            >
          </div>
          <div class="meaning">
            <template v-if="line.term"
              ><b>{{ rule(line.term) }}</b
              ><span>{{ line.term.description }}</span
              ><TermGuide :guide="line.term.guide" /><small
                v-if="line.term.aliases.length"
                >同义词　{{ line.term.aliases.join("、") }}</small
              ></template
            >
            <div v-if="line.issue" class="issue">{{ line.issue }}</div>
            <div v-if="line.previous && !line.same" class="previous">
              <b>编辑区原定义</b
              ><span
                >{{ line.previous.domain }} · {{ line.previous.objectName }} ·
                {{ rule(line.previous) }}</span
              ><span>{{ line.previous.description }}</span
              ><TermGuide :guide="line.previous.guide" /><small
                >同义词　{{ line.previous.aliases.join("、") || "无" }}</small
              >
            </div>
          </div>
          <span class="badge">{{ status(line) }}</span>
        </article>
        <p v-if="!shown.length">没有符合此条件的记录。</p>
      </div>
    </section>
    <div v-if="report" class="dsfoot">
      <span>已选 {{ selected.length }} / {{ lines.length }} 条</span>
      <div class="controls">
        <button @click="run(() => inspect())">
          <RefreshCw :size="14" />重新核对
        </button>
        <button
          class="primary"
          :disabled="!ready"
          @click="
            run(() => inspect(false, true), '已合并到编辑区，请试问后提交复核')
          "
        >
          <Check :size="15" />应用到编辑区
        </button>
      </div>
    </div>
  </div>
</template>
<style scoped>
.term-import {
  font-size: 14px;
}
.term-import .prepare {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.2fr);
  gap: 30px;
}
.guide {
  background: var(--bg);
  border-radius: 8px;
  padding: 18px;
}
.term-import p,
.term-import small {
  color: var(--muted);
  line-height: 1.7;
}
.available,
.controls,
.filters {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.available {
  margin-top: 14px;
}
.available span {
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 5px;
  padding: 4px 8px;
}
.available small {
  margin-right: 6px;
}
.filters button {
  font-size: 13px;
  padding: 6px 10px;
}
.filters button[aria-pressed="true"],
.badge,
.summary {
  background: var(--tint);
  color: var(--green);
}
.summary {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  padding: 12px 14px;
  border-radius: 6px;
}
.warn,
.invalid .badge {
  color: #8c4206;
  background: #fff4de;
}
.records {
  margin-top: 14px;
  max-height: 54vh;
  overflow: auto;
}
.records article {
  display: grid;
  align-items: start;
  grid-template-columns: 88px minmax(120px, 1fr) minmax(180px, 2fr) auto;
  gap: 16px;
  padding: 16px 10px;
  border-bottom: 1px solid var(--edge);
}
.records label {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  margin: 0;
  cursor: pointer;
}
.records input[type="checkbox"] {
  margin: 0;
  accent-color: var(--green);
  width: 16px;
  height: 16px;
  flex: none;
}
.identity,
.meaning,
.previous {
  display: grid;
  gap: 6px;
}
.meaning span {
  white-space: pre-line;
}
.previous {
  background: var(--bg);
  border-left: 2px solid var(--edge);
  padding: 10px;
  font-size: 13px;
}
.badge {
  padding: 3px 8px;
  border-radius: 4px;
  font-size: 12px;
}
.issue {
  color: #b54222;
}
:root[data-theme="dark"] .issue {
  color: #ffa794;
}
.picked {
  box-shadow: inset 2px 0 var(--green);
}
.term-import .dsfoot {
  position: sticky;
  bottom: 0;
  z-index: 1;
  background: var(--panel);
  padding: 12px 16px;
  border: 1px solid var(--edge);
  border-radius: 8px;
}
@media (max-width: 800px) {
  .term-import .prepare {
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
  }
  .records article {
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 8px;
  }
  .identity,
  .meaning {
    grid-column: 1/-1;
  }
  .badge {
    grid-area: 1/2;
  }
  .controls button {
    padding: 7px;
    font-size: 13px;
  }
}
</style>
