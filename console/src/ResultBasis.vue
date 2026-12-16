<script setup lang="ts">
import { computed, ref, useId } from "vue";
import {
  BookOpenCheck,
  CheckCircle2,
  Database,
  SlidersHorizontal,
  X,
} from "lucide-vue-next";
import { api, allowed, busy, type Catalog } from "./api";
import { feedbackReasons } from "./datasetBasis";
import { money, growth } from "./format";
import { executionName, type Result } from "./result";
const props = defineProps<{ result: Result; cat: Catalog }>();
const dialog = ref<HTMLDialogElement>();
const title = useId();
const expanded = ref(false);
const feedback = ref(""),
  posting = ref(false),
  receipt = ref(""),
  problem = ref("");
const maySend = computed(
  () =>
    !!props.result.id &&
    allowed(props.cat, "query:feedback") &&
    allowed(props.cat, "query:run"),
);
const groupName = computed(
  () =>
    (
      ({
        region: "区域",
        channel: "渠道",
        total: "合计",
        month: "自然月",
        both: "区域 × 渠道",
      }) as Record<string, string>
    )[props.result.plan.group] || "未指定",
);
const mode = computed(() => {
  const v = props.result;
  return v.parser
    ? executionName(v.parser)
    : v.id
      ? "从看板继续追问"
      : "看板快照";
});
function open() {
  expanded.value = true;
  dialog.value?.showModal();
}
function close() {
  expanded.value = false;
  if (!posting.value && !receipt.value) {
    feedback.value = "";
    problem.value = "";
  }
}
async function submit() {
  const parent = props.result.id;
  if (
    !parent ||
    !maySend.value ||
    !feedback.value ||
    posting.value ||
    receipt.value
  )
    return;
  problem.value = "";
  posting.value = true;
  try {
    const answer = await api<{ id: string }>("feedback", {
      parent,
      reason: feedback.value,
    });
    receipt.value = answer.id;
  } catch (e) {
    problem.value = e instanceof Error ? e.message : "反馈未提交，请重试";
  } finally {
    posting.value = false;
  }
}
</script>
<template>
  <button
    type="button"
    class="source-trigger"
    aria-haspopup="dialog"
    :disabled="busy"
    @click="open"
  >
    <BookOpenCheck :size="16" />{{ maySend ? "查询依据与反馈" : "查询依据" }}
  </button>
  <dialog ref="dialog" class="basis" :aria-labelledby="title" @close="close">
    <header>
      <h2 :id="title">查询依据</h2>
      <button type="button" aria-label="关闭查询依据" @click="dialog?.close()">
        <X :size="18" />
      </button>
    </header>
    <div v-if="expanded" class="body">
      <div class="metric">
        <div class="intro">
          <b>{{ result.definition[0] }}</b
          ><code>{{ result.version }}</code>
        </div>
        <p>{{ result.definition[1] }}</p>
        <div class="period">
          <div>
            本期<small>{{ result.middle }} 至 {{ result.end }}</small>
          </div>
          <b>{{ money(result.total.current, result.unit) }}</b>
        </div>
        <div class="period">
          <div>
            前期<small>{{ result.start }} 至 {{ result.middle }}</small>
          </div>
          <b>{{ money(result.total.previous, result.unit) }}</b>
        </div>
        <div class="period">
          <span>环比</span><b>{{ growth(result.total.growth) }}</b>
        </div>
        <small
          >日期均不含结束当天。<template v-if="result.plan.group === 'month'"
            >仅拆分已入库的两周，不代表全月。</template
          ></small
        >
      </div>
      <h3><SlidersHorizontal :size="16" />筛选与分组</h3>
      <dl>
        <dt>区域</dt>
        <dd>
          {{
            result.plan.region || result.regions?.join("、") || "全部授权区域"
          }}
        </dd>
        <template v-if="cat.channel && result.dimensions?.includes('channel')"
          ><dt>渠道</dt>
          <dd>{{ result.plan.channel || "全部授权渠道" }}</dd></template
        >
        <dt>分组</dt>
        <dd>{{ groupName }}</dd>
        <dt>事件范围</dt>
        <dd>授权范围内的成功收款与退款</dd>
      </dl>
      <h3><Database :size="16" />数据来源</h3>
      <dl>
        <dt>来源批次</dt>
        <dd class="identifier">{{ result.batch }}</dd>
        <dt>执行方式</dt>
        <dd>
          {{ mode
          }}<span v-if="result.parser === 'model' && result.modelMs != null">
            · 模型耗时 {{ result.modelMs }} 毫秒</span
          >
        </dd>
        <template v-if="result.id"
          ><dt>证据编号</dt>
          <dd class="identifier">{{ result.id }}</dd></template
        >
      </dl>
      <div class="feedback" v-if="maySend">
        <div v-if="receipt" role="status" class="ack">
          <b><CheckCircle2 :size="16" />反馈已记录</b
          ><small>{{ feedback }} · 回执编号 {{ receipt }}</small>
        </div>
        <form v-else @submit.prevent="submit">
          <label
            >结果反馈<select
              v-model="feedback"
              aria-label="结果反馈"
              :disabled="posting"
            >
              <option disabled value="">请选择反馈类型</option>
              <option v-for="v in feedbackReasons" :key="v">
                {{ v }}
              </option>
            </select></label
          >
          <button
            type="submit"
            class="primary"
            :disabled="!feedback || posting"
          >
            {{ posting ? "提交中…" : "提交反馈" }}
          </button>
        </form>
        <p v-if="problem" role="alert">{{ problem }}</p>
      </div>
    </div>
  </dialog>
</template>
<style scoped>
.source-trigger,
.basis header,
.intro,
.period,
.basis h3,
.basis button,
.ack b,
.feedback form {
  display: flex;
  align-items: center;
  gap: 8px;
}
.source-trigger {
  font-size: 13px;
  color: var(--green);
  margin: 4px 0 12px;
  min-height: 34px;
}
.basis {
  color: var(--ink);
  background: var(--panel);
  height: 100dvh;
  max-height: none;
  width: min(476px, 100%);
  max-width: none;
  margin: 0 0 0 auto;
  border: none;
  border-left: 1px solid var(--edge);
  padding: 0;
  overflow: hidden;
  box-shadow: -8px 0 30px #0d20431a;
  overflow-wrap: anywhere;
  font-size: 14px;
}
.basis[open] {
  display: flex;
  flex-direction: column;
}
.basis::backdrop {
  background: #12223e54;
}
.basis header,
.intro,
.period {
  justify-content: space-between;
}
.basis header {
  padding: 14px 22px;
  border-bottom: 1px solid var(--edge);
}
.basis header button {
  border: 0;
  padding: 9px;
  color: var(--muted);
}
.basis h2 {
  margin: 0;
  font-size: 18px;
}
.body {
  padding: 24px;
  overflow: auto;
  overscroll-behavior: contain;
}
.intro {
  flex-wrap: wrap;
}
.intro b {
  font-size: 17px;
}
.intro code {
  background: var(--tint);
  color: var(--green);
  padding: 2px 8px;
  border-radius: 5px;
}
.metric p {
  margin: 6px 0 16px;
}
.period {
  padding: 9px 0;
  border-top: 1px solid var(--edge);
  font-size: 13px;
}
.period b {
  font-size: 15px;
  text-align: right;
}
.metric p + .period b {
  color: var(--green);
}
.period,
.basis small {
  font-variant-numeric: tabular-nums;
}
.basis small {
  display: block;
  font-size: 12px;
}
.basis h3 {
  margin: 24px 0 12px;
  font-size: 15px;
}
.basis h3 svg,
.ack b {
  color: var(--green);
}
.basis dl {
  display: grid;
  grid-template-columns: 82px minmax(0, 1fr);
  gap: 10px 12px;
  margin: 0;
  font-size: 13px;
}
.basis dt {
  color: var(--muted);
}
.basis dd {
  margin: 0;
}
.identifier {
  font-family: Consolas, monospace;
}
.feedback {
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--edge);
}
.feedback form {
  align-items: flex-end;
  flex-wrap: wrap;
}
.feedback label {
  flex: 1;
  min-width: min(170px, 100%);
  margin: 0;
  font-size: 13px;
}
.feedback select,
.feedback button {
  height: 38px;
  padding: 6px 12px;
  font-size: 13px;
}
.feedback p {
  margin-top: 12px;
}
.ack {
  background: var(--tint);
  padding: 13px;
  border-radius: 8px;
}
.ack small {
  margin-top: 6px;
}
@media (max-width: 520px) {
  .body {
    padding: 16px;
  }
  .basis header {
    padding: 10px 16px;
  }
  .basis dl {
    grid-template-columns: 68px minmax(0, 1fr);
  }
  .period {
    flex-wrap: wrap;
  }
}
</style>
