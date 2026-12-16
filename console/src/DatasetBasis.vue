<script setup lang="ts">
import { computed, onBeforeUnmount, ref, useId } from "vue";
import {
  BookOpenCheck,
  CheckCircle2,
  Database,
  LockKeyhole,
  ListFilter,
  X,
} from "lucide-vue-next";
import { allowed, api, busy, type Catalog } from "./api";
import type { Choice } from "./datasets";
import { shapeLabel, summary, type Turn } from "./dialogue";
import { rule, type Answer } from "./vocabulary";
import { explain } from "./indicators";
import { time } from "./sources/model";
import {
  arithmetic,
  feedbackReasons,
  filterTrace,
  type Proof,
  type Receipt,
} from "./datasetBasis";
const props = defineProps<{
  dataset: Choice;
  turn: Turn;
  answer: Answer;
  cat: Catalog;
}>();
const emit = defineEmits<{ failed: [message: string] }>();
const title = useId();
const dialog = ref<HTMLDialogElement>();
const proof = ref<Proof>();
const reason = ref("");
const posting = ref(false);
const problem = ref("");
const maySend = computed(
  () => allowed(props.cat, "query:feedback") && allowed(props.cat, "query:run"),
);
const filters = computed(() =>
  filterTrace(props.turn.intent, proof.value?.prior ?? null),
);
const plan = computed(() => props.answer.calculation?.plan);
const unit = computed(() => plan.value?.rule.unit ?? "");
let serial = 0;
function dispose() {
  serial++;
  proof.value = undefined;
  reason.value = "";
  problem.value = "";
}
onBeforeUnmount(() => {
  dispose();
  dialog.value?.close();
});
function close() {
  if (posting.value) return;
  dispose();
  dialog.value?.close();
}
async function open() {
  if (dialog.value?.open) return;
  dispose();
  const run = serial;
  dialog.value?.showModal();
  const { turn, dataset, answer } = props;
  try {
    const data = await api<Proof>("ask", {
      mode: "basis",
      parent: turn.id,
      dataset: {
        id: dataset.id,
        version: dataset.version,
        indicators: dataset.indicators.id,
        vocabulary: dataset.vocabulary.id,
        scope: dataset.scope,
        filter: "",
        value: "",
      },
    });
    if (run !== serial) return;
    if (
      data.step !== turn.id ||
      data.total !== answer.total ||
      data.rows !== answer.rows
    )
      throw Error("本次结果已变化，请重新查询");
    proof.value = data;
  } catch (e) {
    if (run === serial)
      emit(
        "failed",
        e instanceof Error ? e.message : "无法核对依据，请重新提问",
      );
  }
}
async function submit() {
  if (
    posting.value ||
    !reason.value ||
    !proof.value ||
    proof.value.receipt ||
    !maySend.value
  )
    return;
  const run = serial;
  posting.value = true;
  problem.value = "";
  try {
    const receipt = await api<Receipt>("feedback", {
      dataset: props.dataset.id,
      parent: props.turn.id,
      reason: reason.value,
    });
    if (run === serial && proof.value) proof.value.receipt = receipt;
  } catch (e) {
    if (run !== serial) return;
    const message = e instanceof Error ? e.message : "提交未确认，请稍后重试";
    if (
      e instanceof Error &&
      "status" in e &&
      [401, 403, 409].includes(Number(e.status))
    )
      emit("failed", message);
    else problem.value = message;
  } finally {
    posting.value = false;
  }
}
</script>
<template>
  <button type="button" :disabled="busy" aria-haspopup="dialog" @click="open">
    <BookOpenCheck :size="16" />{{ maySend ? "查询依据与反馈" : "查询依据" }}
  </button>
  <dialog
    class="dataset-basis"
    ref="dialog"
    :aria-labelledby="title"
    @cancel.prevent="close"
  >
    <header>
      <h2 :id="title">查询依据</h2>
      <button
        type="button"
        aria-label="关闭查询依据"
        :disabled="posting"
        @click="close"
      >
        <X :size="18" />
      </button>
    </header>
    <div class="content" v-if="proof">
      <div class="figure">
        <strong>{{ shapeLabel(answer) }}</strong>
        <b
          >{{ proof.total ?? "—"
          }}<small v-if="proof.total !== null">{{ unit }}</small></b
        >
        <div class="formula">{{ arithmetic(proof, answer.calculation) }}</div>
        <p>
          命中 {{ proof.rows }} 行<template v-if="proof.valid !== null">
            · 有效 {{ proof.valid }} 行 · 空值
            {{ proof.rows - proof.valid }} 行</template
          >
        </p>
      </div>
      <div v-if="plan" class="metric-rule">
        <strong>{{ plan.rule.name }} · v{{ plan.version }}</strong>
        <p>{{ explain(plan) }}</p>
        <small
          >按锁定的公式计算，最终保留 {{ plan.rule.scale }} 位小数。{{
            plan.right ? "左右项分别套用各自条件。" : ""
          }}</small
        >
      </div>
      <p v-if="proof.operation === 'avgAt'">
        先计算每期合计，再对有数值的各期求平均。零值参与，缺报和全空期均不计入分母。
      </p>
      <p v-if="proof.operation === 'avg'">
        按全部命中行的有效值求平均，零参与计算，空值不计入分母。{{
          plan ? "" : "结果四舍五入至最多 6 位小数。"
        }}
      </p>
      <h3><ListFilter :size="17" />取数条件</h3>
      <div v-if="proof.prior" class="prior">
        上一步 · {{ summary({ intent: proof.prior }) }}
      </div>
      <p v-else-if="turn.parent">上一步已失效，仅显示当前条件。</p>
      <p v-if="!filters.length">本步未添加维度筛选。</p>
      <div class="trace" v-for="f in filters" :key="String(f.locked) + f.field">
        <span :class="{ removed: f.status === '已移除' }">{{ f.status }}</span>
        <div>
          <LockKeyhole v-if="f.locked" :size="13" />{{ f.field }} = {{ f.value
          }}<small v-if="f.locked"> · 词条固定</small>
        </div>
      </div>
      <p v-for="hit in answer.hits" :key="hit.word">
        {{ hit.word }} → {{ rule(hit.term) }}
      </p>
      <h3><Database :size="16" />数据来源</h3>
      <dl>
        <dt>数据集</dt>
        <dd>{{ dataset.name }} · v{{ dataset.version }}</dd>
        <dt>发布于</dt>
        <dd>{{ time(proof.published) }}</dd>
        <dt>计算范围</dt>
        <dd>当前账号可见的已发布快照</dd>
        <template v-if="answer.hits.length"
          ><dt>业务词典</dt>
          <dd>第 {{ dataset.vocabulary.version }} 版</dd></template
        >
        <dt>查询时间</dt>
        <dd>{{ time(proof.time) }}</dd>
        <dt>步骤编号</dt>
        <dd class="identifier">{{ proof.step }}</dd>
      </dl>
    </div>
    <p class="loading" v-else role="status">正在按当前权限核对查询结果…</p>
    <footer v-if="proof && maySend">
      <div class="receipt" role="status" v-if="proof.receipt">
        <strong
          ><CheckCircle2 :size="17" />反馈已记录 ·
          {{ proof.receipt.reason }}</strong
        ><small>回执编号 {{ proof.receipt.id }}</small
        ><small>{{ time(proof.receipt.time) }}</small>
      </div>
      <form v-else @submit.prevent="submit">
        <label
          >结果反馈<select
            aria-label="结果反馈"
            v-model="reason"
            :disabled="posting"
          >
            <option value="" disabled>请选择反馈类型</option>
            <option v-for="item in feedbackReasons" :key="item">
              {{ item }}
            </option>
          </select></label
        >
        <button class="primary" type="submit" :disabled="posting || !reason">
          {{ posting ? "提交中…" : "提交反馈" }}
        </button>
      </form>
      <p role="alert" v-if="problem">{{ problem }}</p>
    </footer>
  </dialog>
</template>
<style scoped>
.dataset-basis {
  margin: 0 0 0 auto;
  height: 100dvh;
  max-height: none;
  width: min(488px, 100%);
  max-width: none;
  border: none;
  padding: 0;
  overflow: hidden;
  overflow-wrap: anywhere;
  background: var(--panel);
  color: var(--ink);
  font-size: 14px;
  box-shadow: -10px 0 40px #0b194221;
  font-variant-numeric: tabular-nums;
}
.dataset-basis[open] {
  display: flex;
  flex-direction: column;
}
.dataset-basis::backdrop {
  background: #10234466;
}
header,
form,
.trace,
.receipt strong {
  display: flex;
  align-items: center;
  gap: 10px;
}
header {
  justify-content: space-between;
  padding: 14px 22px;
  border-bottom: 1px solid var(--edge);
}
.dataset-basis h2 {
  font-size: 18px;
  margin: 0;
}
header button {
  border: none;
  padding: 8px;
}
.content,
.loading {
  padding: 20px 22px;
  overflow: auto;
  flex: 1;
  min-height: 0;
  line-height: 1.6;
}
.figure {
  background: var(--tint);
  border-radius: 10px;
  padding: 16px 18px;
}
.figure b {
  font-size: 30px;
  display: block;
  color: var(--green);
  margin: 3px 0;
}
.figure b small {
  margin-left: 6px;
  color: inherit;
  font-size: 14px;
}
.formula {
  font-weight: 600;
}
.content p,
.prior {
  margin: 7px 0 0;
  color: var(--muted);
  font-size: 13px;
}
.metric-rule {
  padding-top: 14px;
}
.dataset-basis h3 {
  padding-top: 16px;
  margin: 18px 0 10px;
  border-top: 1px solid var(--edge);
}
.trace {
  margin-top: 8px;
  align-items: baseline;
}
.trace span {
  flex: none;
  font-size: 12px;
  border-radius: 5px;
  color: var(--green);
  background: var(--tint);
  padding: 2px 7px;
}
.trace .removed {
  background: var(--bg);
  color: var(--muted);
}
.trace svg {
  margin-right: 5px;
}
dl {
  display: grid;
  grid-template-columns: 74px minmax(0, 1fr);
  gap: 9px;
  margin: 0;
}
dt {
  color: var(--muted);
}
dd {
  margin: 0;
}
.identifier {
  font-size: 13px;
}
footer {
  padding: 16px 22px;
  border-top: 1px solid var(--edge);
}
form {
  align-items: end;
}
form label {
  flex: 1;
  margin: 0;
  min-width: 0;
}
form select {
  width: 100%;
  margin: 6px 0 0;
}
form button {
  flex: none;
}
.receipt {
  display: grid;
  gap: 6px;
}
.receipt strong {
  color: var(--green);
}
@media (max-width: 520px) {
  header,
  .content,
  footer {
    padding: 14px 16px;
  }
}
</style>
