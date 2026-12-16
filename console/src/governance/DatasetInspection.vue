<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ArrowLeft,
  UsersRound,
  RefreshCw,
  Pencil,
  ScanSearch,
  Columns3,
  ShieldCheck,
} from "lucide-vue-next";
import { api, busy, run } from "../api";
import { time } from "../sources/model";
import type { Choice } from "../datasets";
import {
  describe,
  fieldEffect,
  mode,
  status,
  verdict,
  type Directory,
  type Impact,
  type Subject,
} from "./scopes";
import IndicatorRestrictions from "./IndicatorRestrictions.vue";
import PairComparison from "./PairComparison.vue";
import SubjectSelect from "./SubjectSelect.vue";

const props = defineProps<{ dataset: Choice; work: Directory; url: string }>();
defineEmits<{ back: []; edit: [key: string] }>();
const subject = ref("user-");
type Result = { report: Impact; checkedAt: string };
const result = ref<Result>();
const report = computed(() => result.value?.report);
const decision = computed(() => report.value?.before.decision);
const sources = computed(() => [
  { label: "个人", rule: report.value?.personal },
  { label: "主组织", rule: report.value?.organization },
]);
let attempt = 0;
function inspect() {
  const current = ++attempt;
  result.value = undefined;
  if (subject.value === "user-") return;
  void run(async () => {
    const response = await api<Result>(props.url + "&action=inspect", {
      subject: subject.value,
      version: props.dataset.version,
      base: props.work.state.revision,
    });
    if (current === attempt) result.value = response;
  });
}
watch(subject, inspect);
const pairing = ref(false);
const selected = ref<Subject>();
function startPair() {
  selected.value = report.value?.target;
  result.value = undefined;
  pairing.value = true;
}
function single(person?: Subject) {
  selected.value = person ?? selected.value;
  pairing.value = false;
  const key = selected.value?.key ?? "user-";
  if (subject.value === key) inspect();
  else subject.value = key;
}
</script>
<template>
  <PairComparison
    v-if="pairing"
    class="ds"
    :initial="selected"
    :url="url"
    :dataset="dataset"
    :base="work.state.revision"
    @single="single"
  />
  <div v-else class="ds audit-scope">
    <button class="link" :disabled="busy" @click="$emit('back')">
      <ArrowLeft :size="15" />返回授权列表
    </button>
    <div class="title">
      <div>
        <h1>按人排查</h1>
        <small
          >{{ dataset.name }} · v{{ dataset.version }} ·
          {{ work.rows }} 行</small
        >
      </div>
      <div class="inspector-actions">
        <button :disabled="busy" @click="startPair">
          <UsersRound :size="16" />双人对照
        </button>
        <button v-if="subject !== 'user-'" :disabled="busy" @click="inspect">
          <RefreshCw :size="16" />重新排查
        </button>
      </div>
    </div>
    <div class="layout">
      <section>
        <h2><ScanSearch :size="18" />核对人员</h2>
        <fieldset :disabled="busy">
          <SubjectSelect
            v-model="subject"
            :url="url"
            kind="user"
            directory
            inspect
            :existing="[]"
            :locked="false"
            :confirmed="report?.target ?? selected"
          />
        </fieldset>
        <p>基于已发布快照核对数据范围。实际问数和读取定义还需对应平台角色。</p>
        <template v-if="report && result">
          <h2><ShieldCheck :size="18" />生效依据</h2>
          <div class="line">
            <small>全局策略</small><b>{{ report.globalReason }}</b
            ><span v-if="report.minimum"
              >每个最细分组至少 {{ report.minimum }} 行</span
            >
          </div>
          <div class="line" v-for="item in sources" :key="item.label">
            <small>{{ item.label }}授权</small>
            <b>{{
              item.rule
                ? status(item.rule, Date.parse(result.checkedAt))
                : "未单独设置"
            }}</b>
            <span v-if="item.rule">{{ describe(item.rule) }}</span>
          </div>
        </template>
      </section>
      <section v-if="report && decision && result" aria-live="polite">
        <div class="summary" :class="{ blocked: !decision.enabled }">
          <div>
            <small
              >{{ report.target.name }} ·
              {{ report.target.organization || "未设置主组织" }} ·
              {{ report.before.source }}</small
            >
            <strong>{{ verdict(decision) }}</strong>
            <span v-if="decision.enabled"
              >快照 {{ work.rows }} 行 → 行条件命中
              {{ report.before.matched }} 行 → 样本检查后
              {{ decision.rows }} 行</span
            >
            <div v-for="reason in report.before.reasons" :key="reason">
              {{ reason }}
            </div>
          </div>
          <button
            class="primary"
            :disabled="busy"
            @click="$emit('edit', report.target.key)"
          >
            <Pencil :size="15" />{{
              report.personal ? "编辑个人授权" : "新增个人授权"
            }}
          </button>
        </div>
        <small>核对时间　{{ time(result.checkedAt) }}</small>
        <template v-if="decision.enabled">
          <h2><Columns3 :size="18" />字段权限</h2>
          <table>
            <thead>
              <tr>
                <th>字段</th>
                <th>个人</th>
                <th>主组织</th>
                <th>最终结果</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="field in dataset.fields" :key="field.label">
                <td>{{ field.label }}</td>
                <td v-for="item in sources" :key="item.label">
                  {{ item.rule ? mode(item.rule, field.label) : "—" }}
                </td>
                <td>
                  <b>{{ fieldEffect(report, field.label) }}</b>
                </td>
              </tr>
            </tbody>
          </table>
          <p>隐藏优先于脱敏。依赖受限字段的计算结果也会隐藏。</p>
          <div class="line">
            <span>可用指标　{{ decision.metrics.join("、") || "无" }}</span
            ><span>可用术语　{{ decision.terms.join("、") || "无" }}</span>
          </div>
          <IndicatorRestrictions :items="decision.restrictions" />
          <template v-if="decision.samples.length">
            <h2>可见数据样例 <small>最多 8 组</small></h2>
            <div class="samples">
              <table>
                <thead>
                  <tr>
                    <th v-for="d in decision.dimensions" :key="d">{{ d }}</th>
                    <th>行数</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(row, i) in decision.samples" :key="i">
                    <td v-for="(v, k) in row.labels" :key="k">
                      {{ v ?? "空值" }}
                    </td>
                    <td>{{ row.rows }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </template>
        </template>
        <p v-else>
          当前策略拒绝访问，无法查看样例。请先核对生效依据中的授权状态。
        </p>
      </section>
      <section v-else class="empty">
        <ScanSearch :size="32" />
        <h2>{{ busy ? "正在核对权限" : "选择人员后查看生效范围" }}</h2>
        <p>核对主组织、行条件与字段限制，不会更改授权。</p>
      </section>
    </div>
  </div>
</template>
<style scoped>
.inspector-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.layout {
  display: grid;
  grid-template-columns: minmax(270px, 31%) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
section {
  background: white;
  border: 1px solid var(--edge);
  border-radius: 10px;
  padding: 20px;
  min-width: 0;
  line-height: 1.7;
}
.line {
  display: grid;
  gap: 4px;
  padding: 13px 0;
  border-top: 1px solid var(--edge);
}
h2 {
  margin: 20px 0 12px;
  font-size: 16px;
}
h2:first-child {
  margin-top: 0;
}
.summary {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
  justify-content: space-between;
  padding: 16px;
  border-radius: 8px;
  background: var(--tint);
  margin-bottom: 8px;
}
strong {
  display: block;
  font-size: 22px;
  color: var(--green);
}
.blocked {
  background: #fff4e8;
}
.blocked strong {
  color: #954100;
}
.empty {
  display: grid;
  justify-items: center;
  align-content: center;
  min-height: 280px;
  text-align: center;
}
table {
  width: 100%;
  border-collapse: collapse;
}
th,
td {
  border-bottom: 1px solid var(--edge);
  padding: 10px;
  text-align: left;
}
th {
  background: var(--bg);
}
.samples {
  overflow: auto;
}
.samples th {
  white-space: nowrap;
}
@media (max-width: 900px) {
  .layout {
    grid-template-columns: minmax(0, 1fr);
  }
  section {
    padding: 14px;
  }
  th,
  td {
    padding: 8px 4px;
    font-size: 13px;
    white-space: normal;
  }
  table {
    table-layout: fixed;
  }
  .samples table {
    table-layout: auto;
  }
}
</style>
