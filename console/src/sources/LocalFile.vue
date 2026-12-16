<script setup lang="ts">
import { computed, ref, shallowRef, onBeforeUnmount, watch } from "vue";
import { FileUp, Table2, Check } from "lucide-vue-next";
import { busy, run, error } from "../api";
import {
  readTextFile,
  decode,
  parseText,
  textRange,
  encodings,
  delimiters,
  type Delimiter,
  type Encoding,
} from "./delimited";
import { extract, type Sheet } from "./sheet";
import type { Workbook } from "./workbook";
const props = defineProps<{
  label: string;
  current?: string;
  compact?: boolean;
  disabled?: boolean;
  receive: (data: string, name: string) => void | Promise<void>;
}>();
const book = shallowRef<Workbook>();
const sheet = shallowRef<Sheet>();
const index = ref(0),
  header = ref(1),
  end = ref(1),
  name = ref(""),
  issue = ref(""),
  used = ref(false);
let disposed = false;
onBeforeUnmount(() => {
  disposed = true;
  void book.value?.close();
});
const source = shallowRef<Awaited<ReturnType<typeof readTextFile>>>();
const encoding = ref<Encoding>("utf-8"),
  separator = ref<Delimiter>(","),
  expanded = ref(false);
function readRows() {
  sheet.value = undefined;
  issue.value = "";
  if (!source.value) return;
  try {
    const rows = parseText(
      decode(source.value.bytes, encoding.value),
      separator.value,
    );
    sheet.value = rows;
    header.value =
      rows.rows.find((r) => r.cells.length > 1 && r.number <= 50)?.number ??
      rows.rows[0]?.number ??
      1;
    end.value = last.value;
  } catch (e) {
    issue.value = (e as Error).message;
  }
}
function changeFormat() {
  if (used.value) clear();
  expanded.value = true;
  readRows();
}
const last = computed(() => sheet.value?.rows.at(-1)?.number ?? 0);
const preview = computed(() => {
  if (!sheet.value) return;
  try {
    return {
      data: (source.value ? textRange : extract)(
        sheet.value,
        header.value,
        end.value,
      ),
    };
  } catch (e) {
    return { error: (e as Error).message };
  }
});
function clear() {
  used.value = false;
  error.value = "";
  void props.receive("", "");
}
watch(
  [header, end],
  () => {
    if (used.value) clear();
  },
  { flush: "sync" },
);
async function switchSheet() {
  clear();
  issue.value = "";
  sheet.value = undefined;
  try {
    const parsed = await book.value!.read(index.value);
    if (disposed) return;
    sheet.value = parsed;
    header.value = Math.min(50, parsed.rows[0].number);
    end.value = last.value;
  } catch (e) {
    issue.value =
      e instanceof Error && /[\u4e00-\u9fff]/.test(e.message)
        ? e.message
        : "无法读取工作表，请检查格式";
  }
}
function select(file?: File) {
  if (!file || props.disabled || busy.value) return;
  void run(async () => {
    clear();
    name.value = "";
    issue.value = "";
    sheet.value = undefined;
    source.value = undefined;
    expanded.value = false;
    const prev = book.value;
    book.value = undefined;
    await prev?.close();
    if (disposed) return;
    if (/\.(csv|tsv|txt)$/i.test(file.name)) {
      const detected = await readTextFile(file);
      if (disposed) return;
      name.value = file.name;
      source.value = detected;
      encoding.value = detected.encoding;
      separator.value = detected.delimiter;
      readRows();
      const quick =
        /\.csv$/i.test(file.name) &&
        detected.certain &&
        encoding.value === "utf-8" &&
        separator.value === "," &&
        header.value === 1 &&
        preview.value?.data;
      expanded.value = true;
      if (quick) {
        await props.receive(decode(detected.bytes, "utf-8"), file.name);
        used.value = true;
        expanded.value = false;
      }
      return;
    }
    if (!/\.xlsx$/i.test(file.name))
      throw Error("请选择 CSV、TSV、TXT 或 .xlsx 工作簿");
    const { openWorkbook } = await import("./workbook");
    const opened = await openWorkbook(file);
    if (disposed) {
      await opened.close();
      return;
    }
    book.value = opened;
    index.value = 0;
    name.value = file.name;
    await switchSheet();
  });
}
function upload(e: Event) {
  const el = e.target as HTMLInputElement;
  select(el.files?.[0]);
  el.value = "";
}
function useSheet() {
  const result = preview.value?.data;
  if (!result) return;
  if (source.value) {
    void run(async () => {
      await props.receive(result.file, name.value);
      used.value = true;
    });
    return;
  }
  if (!book.value) return;
  const filename =
    name.value +
    " · " +
    book.value.names[index.value] +
    " · 第 " +
    header.value +
    "–" +
    end.value +
    " 行";
  void run(async () => {
    await props.receive(result.file, filename);
    used.value = true;
  });
}
</script>
<template>
  <div class="local-file">
    <label
      :class="compact ? 'compact' : 'dc-upload'"
      @dragover.prevent
      @drop.prevent="select($event.dataTransfer?.files[0])"
    >
      <FileUp v-if="!compact" :size="26" />
      <b>{{
        name || current || (compact ? "选择本次文件" : "点击选择或拖入本地文件")
      }}</b>
      <small
        >{{ name || current ? "点击重新选择 · " : "" }}Excel (.xlsx)、CSV、TSV
        或 TXT · 最大 2 MB</small
      >
      <input
        type="file"
        :aria-label="label"
        :disabled="disabled || busy"
        accept=".csv,text/csv,.tsv,.txt,.xlsx"
        @change="upload"
      />
    </label>
    <div v-if="source && !expanded" class="quick">
      <small
        >UTF-8 · 逗号 · {{ preview?.data?.count }} 条数据 ·
        {{ preview?.data?.fields.length }} 列</small
      >
      <button
        type="button"
        class="link"
        :disabled="busy || disabled"
        @click="expanded = true"
      >
        调整读取格式
      </button>
    </div>
    <div class="book" v-if="book || (source && expanded)">
      <div v-if="book" class="book-head">
        <Table2 :size="17" /><b>选择工作表</b
        ><small>{{ book.names.length }} 张可见表</small>
      </div>
      <template v-else-if="source">
        <div class="book-head">
          <Table2 :size="17" /><b>文本导入设置</b
          ><small>{{ used ? "已应用" : "待核对" }}</small>
        </div>
        <small class="local-note"
          >建议 {{ encodings[source.encoding] }} ·
          {{
            delimiters[source.delimiter]
          }}。请核对字段名和列数，变更格式将重新识别范围。</small
        >
      </template>
      <div class="ranges" :class="{ text: source }">
        <template v-if="source">
          <label
            >文件编码<select
              aria-label="文件编码"
              v-model="encoding"
              @change="changeFormat"
              :disabled="disabled || busy"
            >
              <option v-for="(v, k) in encodings" :key="k" :value="k">
                {{ v }}
              </option>
            </select></label
          >
          <label
            >列分隔符<select
              aria-label="列分隔符"
              v-model="separator"
              @change="changeFormat"
              :disabled="disabled || busy"
            >
              <option v-for="(v, k) in delimiters" :key="k" :value="k">
                {{ v }}
              </option>
            </select></label
          >
        </template>
        <label v-if="book"
          >工作表<select
            aria-label="工作表"
            v-model="index"
            :disabled="disabled || busy"
            @change="run(switchSheet)"
          >
            <option v-for="(title, i) in book.names" :value="i" :key="i">
              {{ title }}
            </option>
          </select></label
        >
        <label
          >标题行<input
            type="number"
            aria-label="标题行"
            v-model.number="header"
            min="1"
            max="50"
            :disabled="disabled || busy"
        /></label>
        <label
          >结束行<input
            type="number"
            aria-label="结束行"
            v-model.number="end"
            :max="last"
            min="2"
            :disabled="disabled || busy"
        /></label>
      </div>
      <small v-if="last"
        >末行是第 {{ last }} 行，标题行以上和结束行之后的内容不导入。{{
          source ? "引号内换行按同一条记录计数。" : ""
        }}</small
      >
      <p class="issue" role="alert" v-if="issue || preview?.error">
        {{ issue || preview?.error }}
      </p>
      <template v-if="preview?.data">
        <div class="summary" role="status">
          {{ preview.data.count }} 条数据 · {{ preview.data.fields.length }} 列
          · {{ preview.data.missing }} 个空值<span v-if="preview.data.skipped">
            · 已跳过 {{ preview.data.skipped }} 个空行</span
          >
        </div>
        <div class="headers">
          <span v-for="(f, i) in preview.data.fields" :key="i"
            >{{ f
            }}<small v-if="preview.data.blanks[i]"
              >缺 {{ preview.data.blanks[i] }}</small
            ></span
          >
        </div>
        <button
          type="button"
          :disabled="disabled || used || busy"
          @click="useSheet"
        >
          <Check :size="15" />{{
            source
              ? used
                ? "已应用读取设置"
                : "应用读取设置"
              : used
                ? "已使用此工作表"
                : "使用此工作表"
          }}
        </button>
      </template>
      <small v-if="source" class="local-note"
        >本机解析，确认后按文本保留前导零，仅使用所选范围。{{
          preview?.data?.fields.length === 1
            ? "当前只有一列，请确认分隔符。"
            : ""
        }}</small
      >
      <small v-else class="local-note"
        >仅在本机解析，只提交所选范围。数值按存储值读取，公式请先粘贴为值。</small
      >
    </div>
  </div>
</template>
<style scoped>
.dc-upload {
  display: flex;
  align-items: center;
  flex-direction: column;
  gap: 6px;
  position: relative;
  text-align: center;
  border: 1px dashed var(--edge);
  border-radius: 8px;
  padding: 30px 16px;
  background: var(--bg);
  cursor: pointer;
  overflow-wrap: anywhere;
  margin-bottom: 8px;
}
.dc-upload:hover,
.dc-upload:focus-within {
  background: var(--tint);
  border-color: var(--green);
}
label.dc-upload input[type="file"] {
  opacity: 0;
  position: absolute;
  inset: 0;
  margin: 0;
  cursor: pointer;
  height: 100%;
  width: 100%;
}
.dc-upload svg {
  color: var(--green);
}

.local-file,
.ranges label,
.ranges input,
.ranges select {
  min-width: 0;
  max-width: 100%;
}
.compact {
  display: grid;
  position: relative;
  gap: 4px;
  background: var(--bg);
  border: 1px dashed var(--edge);
  padding: 12px;
  border-radius: 7px;
  cursor: pointer;
  overflow-wrap: anywhere;
}
.compact:focus-within,
.compact:hover {
  border-color: var(--green);
}
.compact input {
  position: absolute;
  opacity: 0;
  width: 100%;
  height: 100%;
  inset: 0;
  cursor: pointer;
  margin: 0;
}
.book {
  border: 1px solid var(--edge);
  border-radius: 8px;
  padding: 14px;
  margin: 10px 0;
  container-type: inline-size;
  overflow-wrap: anywhere;
}
.book-head,
.summary,
.headers {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 14px;
}
.book-head small {
  margin-left: auto;
}
.book-head svg,
.summary {
  color: var(--green);
}
.ranges {
  display: grid;
  grid-template-columns: minmax(0, 2fr) repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.ranges label {
  font-size: 13px;
  margin: 12px 0 4px;
  display: block;
}
.ranges input,
.ranges select {
  width: 100%;
  font-size: 14px;
  padding: 7px;
}
.headers {
  max-height: 124px;
  overflow: auto;
  margin: 10px 0 14px;
}
.headers span {
  background: var(--bg);
  padding: 4px 8px;
  border-radius: 4px;
  font-size: 13px;
}
.headers small {
  margin-left: 6px;
  color: var(--danger, #a33411);
}
.summary,
.local-note {
  display: block;
  margin-top: 12px;
}
.book button {
  color: var(--green);
}
.book button:disabled {
  opacity: 1;
  background: var(--tint);
}
.issue {
  color: var(--danger, #a33411);
  font-size: 14px;
}
.quick {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  justify-content: space-between;
  margin-top: 5px;
}
.quick button {
  font-size: 13px;
}
.ranges.text {
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 1.3fr) repeat(
      2,
      minmax(0, 1fr)
    );
}
@container (max-width:620px) {
  .ranges.text {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 0 10px;
  }
}
@container (max-width:440px) {
  .ranges {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 0 10px;
  }
  .ranges:not(.text) label:first-child {
    grid-column: 1/-1;
  }
}
</style>
