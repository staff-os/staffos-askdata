<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { Search, KeyRound, RefreshCw, ListChecks } from "lucide-vue-next";
import { api, busy } from "../api";
import { time, type Source } from "./model";
import LocalFile from "./LocalFile.vue";
import { completeness, matches, type Report } from "./profile";
const props = defineProps<{
  source: Source;
  file?: string;
  filename?: string;
}>();
const selected = ref(""),
  filenameHint = ref(""),
  keys = ref<string[]>([]),
  report = ref<Report>(),
  error = ref(""),
  loading = ref(false);
const keyword = ref(""),
  filter = ref("");
const fields = computed(
  () =>
    report.value?.fields.filter((f) =>
      matches(f, keyword.value, filter.value),
    ) ?? [],
);
const stats = computed(() => {
  const r = report.value;
  return r
    ? [
        ["数据行", r.rows],
        ["字段", r.fields.length],
        ["含缺失的字段", r.fields.filter((f) => f.counts.missing).length],
        ["单列候选键", r.fields.filter((f) => f.counts.candidate).length],
      ]
    : [];
});
const disabled = computed(
  () =>
    loading.value ||
    busy.value ||
    props.source.paused ||
    (props.source.ref === "csv" && !props.file && !selected.value),
);
watch(keys, () => {
  if (report.value) report.value.key = null;
});
function receive(data: string, name: string) {
  selected.value = data;
  filenameHint.value = name;
  report.value = undefined;
  keys.value = [];
  error.value = keyword.value = filter.value = "";
}
async function scan(checkKey = false) {
  if (disabled.value) return;
  loading.value = true;
  error.value = "";
  report.value = undefined;
  if (!checkKey) keys.value = [];
  try {
    const file = selected.value || props.file;
    report.value = await api<Report>("sources/preview?profile=true", {
      source: props.source.id,
      revision: props.source.revision,
      file,
      keys: keys.value,
    });
  } catch (e) {
    error.value = e instanceof Error ? e.message : "检查失败，请重试";
  } finally {
    loading.value = false;
  }
}
</script>
<template>
  <div class="profile" :aria-busy="loading">
    <div class="dc-tools">
      <div>
        <h2><ListChecks :size="17" />字段质量检查</h2>
        <small v-if="source.paused">连接已暂停，恢复后可检查。</small>
        <small v-else
          >{{
            source.ref === "csv"
              ? filename || "选择本次检查的 Excel 或 CSV"
              : "当前对象 · " + source.object
          }}
          · 最多 10,000 行，仅返回统计</small
        >
      </div>
      <div class="dc-actions">
        <button
          :class="{ primary: !report }"
          :disabled="disabled"
          @click="scan()"
        >
          <RefreshCw :size="15" v-if="report" />{{
            loading ? "检查中…" : report ? "重新检查" : "开始检查"
          }}
        </button>
      </div>
    </div>
    <LocalFile
      v-if="source.ref === 'csv' && !file && !source.paused"
      :key="source.id"
      compact
      label="选择质量检查 CSV 或 Excel"
      :current="filenameHint"
      :disabled="loading"
      :receive="receive"
    />
    <div v-if="error" class="message bad" role="alert">{{ error }}</div>
    <template v-if="report">
      <div class="stats">
        <div v-for="[label, n] in stats" :key="label">
          <small>{{ label }}</small
          ><strong>{{ n }}</strong>
        </div>
      </div>
      <div class="keybox">
        <div class="keyline">
          <b><KeyRound :size="15" /> 候选键</b>
          <span v-if="!keys.length"
            >从下表勾选 1 至 4 列，检查能否唯一标识每一行。</span
          >
          <span v-else>{{ keys.join(" ＋ ") }}</span>
          <div class="dc-actions">
            <button v-if="keys.length" class="dc-link" @click="keys = []">
              清空选择
            </button>
            <button :disabled="disabled || !keys.length" @click="scan(true)">
              核验选中列
            </button>
          </div>
        </div>
        <div
          v-if="report.key"
          class="verdict"
          :class="{ good: report.key.candidate }"
          role="status"
        >
          <b>{{
            !report.rows
              ? "暂无数据，无法判断"
              : report.key.candidate
                ? "本次数据可唯一标识每一行"
                : "无法唯一标识每一行"
          }}</b>
          <span v-if="report.rows"
            >缺失 {{ report.key.missing }} 行 · 不同组合
            {{ report.key.distinct }} 个 · 重复
            {{ report.key.duplicateGroups }} 组 · 额外重复
            {{ report.key.extra }} 行</span
          >
        </div>
      </div>
      <div class="dc-tools">
        <div class="dc-actions">
          <label class="dc-search"
            ><Search :size="15" /><input
              v-model="keyword"
              placeholder="搜索字段名称"
              aria-label="搜索质量字段"
          /></label>
          <select v-model="filter" aria-label="按字段质量筛选">
            <option value="">全部字段</option>
            <option value="缺失">有缺失</option>
            <option value="重复">有重复</option>
            <option value="候选">单列候选键</option>
          </select>
        </div>
        <small
          >显示 {{ fields.length }} 个字段 · {{ time(report.checkedAt) }}</small
        >
      </div>
      <div v-if="!report.rows" class="message">
        本次读取没有数据行，无法判断字段完整性和唯一性。
      </div>
      <div v-if="fields.length" class="dc-scroll">
        <table class="dc-table" aria-label="字段质量统计">
          <thead>
            <tr>
              <th>字段 / 类型</th>
              <th>完整率</th>
              <th>NULL</th>
              <th>空白</th>
              <th>不同值</th>
              <th>单次值</th>
              <th>额外重复行</th>
              <th>单列判断</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="f in fields" :key="f.name">
              <td>
                <label
                  ><input
                    v-model="keys"
                    type="checkbox"
                    :aria-label="'选为键列 ' + f.name"
                    :value="f.name"
                    :disabled="keys.length >= 4 && !keys.includes(f.name)"
                  /><span
                    ><b>{{ f.name }}</b
                    ><small
                      >{{ f.type }}{{ f.primary ? " · 来源主键" : "" }}</small
                    ></span
                  ></label
                >
              </td>
              <td>
                <progress
                  v-if="report.rows"
                  :aria-label="f.name + ' 完整率'"
                  :max="report.rows"
                  :value="report.rows - f.counts.missing"
                />{{ completeness(report.rows, f.counts.missing) }}
              </td>
              <td :class="{ warn: f.nulls }">{{ f.nulls }}</td>
              <td :class="{ warn: f.blanks }">{{ f.blanks }}</td>
              <td>{{ f.counts.distinct }}</td>
              <td>{{ f.counts.singletons }}</td>
              <td :class="{ warn: f.counts.extra }">{{ f.counts.extra }}</td>
              <td>
                <span :class="{ good: f.counts.candidate }">{{
                  !report.rows
                    ? "无数据"
                    : f.counts.candidate
                      ? "候选键"
                      : f.counts.missing
                        ? "有缺失"
                        : "有重复"
                }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="message" v-else>
        没有符合条件的字段。<button
          class="dc-link"
          @click="keyword = filter = ''"
        >
          清除筛选
        </button>
      </div>
      <small class="message"
        >去掉首尾空白后按文本比较，区分大小写。NULL
        和空白均算缺失，不参与去重。单次值只出现一次，额外重复行不含每组首次出现的行。核验会重新读取，结果仅适用于本次数据。</small
      >
    </template>
  </div>
</template>
<style scoped>
.profile {
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  padding: 16px 0;
  row-gap: 14px;
  border-block: 1px solid var(--edge);
}
.stats div {
  padding: 0 22px;
  border-left: 1px solid var(--edge);
}
.stats div:first-child {
  border: 0;
}
.stats strong {
  font-size: 22px;
  font-weight: 600;
}
.keybox {
  background: var(--bg);
  padding: 14px 22px;
}
.keyline,
.verdict,
td label,
.keyline b {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.keyline span {
  flex: 1 1 160px;
  color: var(--muted);
}
.keyline b,
td label {
  flex-wrap: nowrap;
}
.verdict {
  margin-top: 12px;
  background: var(--warning-bg);
  color: var(--warning);
  padding: 10px 12px;
  border-radius: 6px;
}
.profile td label {
  cursor: pointer;
  white-space: normal;
  min-width: 126px;
  max-width: 240px;
}
.profile input[type="file"] {
  max-width: 100%;
  width: 240px;
}
.profile input[type="checkbox"] {
  flex: none;
  accent-color: var(--green);
}
.profile .dc-actions {
  max-width: 100%;
  flex-wrap: wrap;
}
.profile .dc-table td:not(:first-child),
.profile th {
  white-space: nowrap;
}
progress {
  width: 52px;
  height: 8px;
  accent-color: var(--success);
  margin-right: 8px;
}
.message {
  display: block;
  padding: 14px 22px;
}
.warn {
  color: var(--warning);
}
.bad {
  color: var(--failure);
}
.good {
  color: var(--success);
  background: var(--success-bg);
}
td .good {
  padding: 3px 7px;
  border-radius: 5px;
}
@media (max-width: 700px) {
  .stats {
    grid-template-columns: 1fr 1fr;
  }
  .stats div,
  .message,
  .keybox {
    padding-inline: 14px;
  }
  .profile .dc-tools {
    align-items: stretch;
    flex-direction: column;
  }
}
</style>
