<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { askDiscard, afterLeave } from "./leave";
import { computed, ref, onMounted, watch } from "vue";
import {
  BookOpen,
  ArrowRight,
  Plus,
  Search,
  RefreshCw,
  Trash2,
  FilePenLine,
  Play,
  Send,
  Check,
  History,
  FileUp,
} from "lucide-vue-next";
import { allowed, api, busy, run, loadPage, error, type Catalog } from "./api";
import { type Choice, operations } from "./datasets";
import { time } from "./sources/model";
import {
  replayValue,
  type Answer,
  type Trial,
  type Impact,
  type Workspace,
  type Term,
  different,
  matching,
  example,
  fresh,
  rule,
} from "./vocabulary";
import TermGuide from "./TermGuide.vue";
import TermTrials from "./TermTrials.vue";
import TermImpact from "./TermImpact.vue";
import TermDirectory from "./TermDirectory.vue";
import { inBranch, pathError } from "./termDomains";
import TermTransfer from "./TermTransfer.vue";
import TermImport from "./TermImport.vue";
import { baseTerms } from "./termImport";
import VocabularyRecovery from "./VocabularyRecovery.vue";
import TermLineage from "./TermLineage.vue";
import TermConditions from "./TermConditions.vue";
import { assignConditions } from "./vocabulary";
import "./dataset.css";
const confirmAction = useConfirmation();
const props = defineProps<{
  dataset: Choice;
  cat: Catalog;
  refresh: () => Promise<void>;
}>();
defineEmits<{ ask: [id: string] }>();
const recovery = ref<InstanceType<typeof VocabularyRecovery>>();
const comparing = ref(false);
const transferring = ref(false);
const transfer = ref<InstanceType<typeof TermTransfer>>();
const importing = ref(false);
function applyTerms(terms: Term[], focus: string) {
  branch.value = "";
  rows.value = terms;
  question.value = "";
  query.value = "";
  index.value = Math.max(
    0,
    terms.findIndex((t) => t.name === focus),
  );
  trial.value = undefined;
  importing.value = false;
}
const state = ref<Workspace>();
const mode = ref<"live" | "review" | "edit">("live");
const rows = ref<Term[]>([]),
  index = ref(0),
  query = ref(""),
  question = ref(""),
  reason = ref(""),
  saved = ref("");
type Preview = {
  stamp: string;
  answer: Answer;
  examples: Trial[];
  impact?: Impact;
};
const trial = ref<Preview>();
const impact = computed(() =>
  mode.value === "review" ? state.value?.pendingImpact : trial.value?.impact,
);
let revision = 0;
const trials = computed(() =>
  mode.value === "review"
    ? state.value?.pending?.examples
    : trial.value?.examples,
);
const result = computed(() =>
  mode.value === "review" ? state.value?.pending?.sample : trial.value?.answer,
);
const pending = computed(() => state.value?.pending);
const canReview = computed(
  () =>
    allowed(props.cat, "definition:approve") &&
    pending.value?.author !== props.cat.user,
);
const changes = computed(() =>
  different(state.value?.live.terms || [], rows.value),
);
const dims = computed(() =>
  props.dataset.fields.filter((f) => f.role !== "number"),
);
const branch = ref("");
const item = computed(() =>
  found.value.length ? rows.value[index.value] : undefined,
);
function selectBranch(path: string) {
  branch.value = path;
  query.value = "";
  index.value = found.value[0]?.i ?? 0;
}
function applyBranch(next: Term[], path: string) {
  rows.value = next;
  branch.value = path;
  query.value = "";
}
watch(
  query,
  () => {
    if (found.value.length && !found.value.some((r) => r.i === index.value))
      index.value = found.value[0].i;
  },
  { flush: "sync" },
);
const numeric = computed(
  () =>
    props.dataset.fields.find((f) => f.label === item.value?.field)?.role ===
    "number",
);
const found = computed(() =>
  rows.value
    .map((term, i) => ({ term, i }))
    .filter(
      (r) =>
        (!branch.value ||
          (!pathError(r.term.domain) &&
            inBranch(r.term.domain, branch.value))) &&
        matching(r.term, query.value),
    ),
);
const editing = computed(() => mode.value === "edit");
const snapshot = () => JSON.stringify([rows.value, question.value]);
function canLeave() {
  if (transferring.value) return transfer.value?.canLeave() ?? true;
  if (comparing.value) return recovery.value?.canLeave() ?? true;
  return (
    !editing.value ||
    saved.value === snapshot() ||
    askDiscard("词典修改", "离开后，本次未保存的术语修改将丢失。")
  );
}
defineExpose({ canLeave });
watch(
  [rows, question],
  () => {
    revision++;
    trial.value = undefined;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
const url = (part = "") =>
  "definitions" + part + "?dataset=" + encodeURIComponent(props.dataset.id);
function reset(next: typeof mode.value, terms: Term[], q = "") {
  importing.value = false;
  branch.value = "";
  mode.value = next;
  rows.value = JSON.parse(JSON.stringify(terms));
  question.value = q;
  query.value = "";
  reason.value = "";
  index.value = 0;
  trial.value = undefined;
  error.value = "";
  saved.value = snapshot();
}
async function show(next: "live" | "review") {
  if (!(await canLeave()) || !state.value) return;
  if (next === "review" && pending.value)
    reset(next, pending.value.form.terms, pending.value.form.question);
  else reset("live", state.value.live.terms);
}
async function load(refresh = false) {
  if (refresh) await props.refresh();
  const data = await api<Workspace>(url());
  if (data.version !== props.dataset.version)
    throw Error("数据集已更新，请刷新数据集");
  transferring.value = false;
  comparing.value = false;
  state.value = data;
  if (data.pending)
    reset("review", data.pending.form.terms, data.pending.form.question);
  else reset("live", data.live.terms);
}
onMounted(() => loadPage(() => load()));
function edit() {
  const s = state.value;
  if (!s) return;
  reset("edit", s.draft?.form.terms ?? s.live.terms, s.draft?.form.question);
  if (!rows.value.length && !s.draft) add();
}
function add() {
  const term = fresh(props.dataset.fields, item.value);
  if (branch.value) term.domain = branch.value;
  rows.value.push(term);
  index.value = rows.value.length - 1;
  query.value = "";
}
function copy(terms: Term[]) {
  transferring.value = false;
  reset("edit", terms);
  saved.value = "";
}
async function remove() {
  if (
    !(await confirmAction(
      "移除术语",
      "此术语将从当前草稿移除，审核通过后才会影响问数。",
      "移除术语",
      "danger",
    ))
  )
    return;
  rows.value.splice(index.value, 1);
  branch.value = "";
  index.value = Math.max(0, index.value - 1);
  question.value = "";
  query.value = "";
}
function body() {
  const s = state.value!;
  return {
    version: props.dataset.version,
    base: s.live.id,
    revision: s.draft?.id || "",
    terms: rows.value,
    question: question.value.trim(),
    stamp: trial.value?.stamp || "",
  };
}
async function save(action: "draft" | "submit" | "discard") {
  await api(url() + "&action=" + action, body());
  await load();
}
async function discard() {
  if (
    await confirmAction(
      "丢弃词典草稿",
      "这份私人草稿将永久删除，已发布的词典不受影响。",
      "丢弃草稿",
      "danger",
    )
  )
    run(() => save("discard"), "已丢弃草稿");
}
async function decide(approve: boolean) {
  if (
    !pending.value ||
    !(await confirmAction(
      approve ? "发布业务词典" : "退回词典申请",
      approve
        ? "审核通过后，送审版本将替换当前生效词典。"
        : "申请将退回给提交人，并保留本次修改意见。",
      approve ? "通过并发布" : "退回申请",
      approve ? "review" : "warning",
    ))
  )
    return;
  const id = pending.value.id;
  run(
    async () => {
      await api(url("/review"), {
        version: props.dataset.version,
        id,
        approve,
        reason: reason.value.trim(),
      });
      await load(true);
    },
    approve ? "业务词典已发布" : "已退回",
  );
}
async function test() {
  trial.value = undefined;
  const start = revision;
  const result = await api<Preview>(url("/preview"), body());
  if (start === revision) trial.value = result;
}
const aliasText = ref("");
watch(
  item,
  (t) => {
    aliasText.value = t?.aliases.join("，") || "";
  },
  { immediate: true, flush: "sync" },
);
function aliases(event: Event) {
  aliasText.value = (event.target as HTMLInputElement).value;
  if (!item.value) return;
  item.value.aliases = (event.target as HTMLInputElement).value
    .split(/[,，、\s]+/)
    .filter(Boolean);
}
</script>
<template>
  <div class="ds voc">
    <div class="title">
      <div>
        <h1>业务词典</h1>
        <small
          >{{ dataset.name }} · 数据集 v{{ dataset.version
          }}<template v-if="state">
            ·
            {{
              state.live.version
                ? "生效词典第 " + state.live.version + " 版"
                : "尚未发布词典"
            }}
            · {{ state.live.terms.length }} 条生效</template
          ></small
        >
      </div>
      <div class="row" v-if="!transferring">
        <button
          v-if="
            editing &&
            !importing &&
            allowed(cat, 'definition:preview') &&
            allowed(cat, 'query:run')
          "
          :disabled="busy"
          @click="
            importing = true;
            error = '';
          "
        >
          <FileUp :size="15" />批量导入
        </button>
        <button
          v-if="!importing"
          :disabled="busy"
          @click="afterLeave(canLeave(), () => run(() => load(true)))"
        >
          <RefreshCw :size="15" />刷新词典
        </button>
        <button
          v-if="!editing && !comparing && state?.prior"
          :disabled="busy"
          @click="comparing = true"
        >
          <History :size="15" />版本对比
        </button>
        <button
          v-if="!comparing && !editing && state?.live.terms.length"
          :disabled="busy"
          @click="$emit('ask', dataset.id)"
        >
          去问数 <ArrowRight :size="15" />
        </button>
        <button
          class="primary"
          v-if="!comparing && !editing && state?.edit && !pending"
          :disabled="busy"
          @click="edit"
        >
          <FilePenLine :size="16" />{{
            state.draft
              ? "继续草稿"
              : state.live.version
                ? "编辑词典"
                : "创建词典"
          }}
        </button>
      </div>
    </div>
    <fieldset :disabled="busy" v-if="state">
      <TermTransfer
        v-if="
          transferring &&
          state.previous &&
          state.previousFields &&
          state.previousVersion
        "
        ref="transfer"
        :source="state.previous"
        :fields="dataset.fields"
        :previous="state.previousFields"
        :from="state.previousVersion"
        :version="state.version"
        :url="url('/preview')"
        :options="state.options ?? {}"
        @close="transferring = false"
        @apply="copy"
      />
      <TermImport
        v-else-if="editing && importing"
        :url="url('/preview')"
        :fields="dataset.fields"
        :form="{ ...body(), terms: baseTerms(rows, dataset.fields) }"
        @back="importing = false"
        @apply="applyTerms"
      />
      <VocabularyRecovery
        v-else-if="comparing && state.prior"
        ref="recovery"
        :first="state.prior"
        :state="state"
        :path="url('/restore')"
        :reload="load"
        @close="comparing = false"
      />
      <template v-else>
        <div class="tabs" v-if="pending">
          <button :aria-pressed="mode === 'review'" @click="show('review')">
            待复核 · {{ pending.form.terms.length }}
          </button>
          <button :aria-pressed="mode === 'live'" @click="show('live')">
            当前生效 · {{ state.live.terms.length }}
          </button>
        </div>
        <div v-if="mode === 'review' && pending?.recovery" class="banner">
          <b>整版恢复申请 · {{ time(pending.recovery.published) }} 发布</b>
          <span>恢复原因　{{ pending.recovery.reason }}</span
          ><span
            >原试问　{{ pending.form.question }} · 生效版
            {{ replayValue(pending.recovery.active) }} → 恢复后
            {{ pending.sample?.total ?? "无有效数值" }}</span
          >
        </div>
        <div class="banner" v-if="state.draft && !pending">
          <b>{{ state.draft.reason ? "上次申请已退回" : "私人草稿" }}</b>
          {{ state.draft.reason || "仅自己可见，审核通过后才会更新问数。" }}
          <button v-if="!editing" @click="discard">丢弃草稿</button>
        </div>
        <div v-if="!rows.length && !editing && !pending" class="intro">
          <BookOpen :size="30" />
          <h2>用业务说法查数据</h2>
          <p>
            把团队常用的称呼映射到本版字段。比如“货值”可以指库存金额，也可以增加条件，只统计重点批次。
          </p>
          <p v-if="state.edit">
            提交前可以试问。请先在数据集授权中添加另一位有复核权限的同事。
          </p>
          <template
            v-if="
              state.edit &&
              state.previous?.terms.length &&
              state.previousVersion &&
              allowed(cat, 'definition:preview') &&
              allowed(cat, 'query:run')
            "
          >
            <p>
              数据集 v{{ state.previousVersion }} 有
              {{ state.previous.terms.length }}
              条已发布术语，可核对后载入编辑区。
            </p>
            <button @click="transferring = true">核对旧版词典</button>
          </template>
        </div>
        <section v-else class="workspace">
          <aside>
            <div class="dsbar">
              <h2><BookOpen :size="17" />术语 {{ rows.length }}</h2>
              <button v-if="editing" :disabled="rows.length >= 48" @click="add">
                <Plus :size="14" />添加术语
              </button>
            </div>
            <TermDirectory
              :rows="rows"
              :branch="branch"
              :editing="editing"
              @select="selectBranch"
              @apply="applyBranch"
            />
            <label class="find"
              ><Search :size="16" /><input
                type="search"
                placeholder="术语、别名、字段、条件值、业务域或负责人"
                aria-label="搜索业务词典"
                v-model="query"
            /></label>
            <div class="terms-list">
              <button
                v-for="entry in found"
                :key="entry.i"
                :aria-pressed="index === entry.i"
                @click="index = entry.i"
              >
                <span>{{ entry.term.name || "未命名术语" }}</span
                ><small
                  >{{ entry.term.domain || "待填业务域" }} ·
                  {{ entry.term.field || "未绑定" }}</small
                >
              </button>
              <p v-if="!found.length">
                {{ rows.length ? "未找到匹配术语" : "暂无术语" }}
              </p>
            </div>
          </aside>
          <div class="right" @input.capture="query = ''">
            <template v-if="item">
              <div class="dsbar">
                <h2>{{ editing ? "编辑术语" : item.name }}</h2>
                <button v-if="editing" class="link" @click="remove">
                  <Trash2 :size="14" />移除术语
                </button>
                <small v-else>{{ item.domain }} / {{ item.objectName }}</small>
              </div>
              <template v-if="editing">
                <div class="grid">
                  <label
                    >术语名称<input
                      v-model="item.name"
                      maxlength="32"
                      placeholder="例如，重点货值"
                  /></label>
                  <label
                    >绑定字段<select
                      v-model="item.field"
                      aria-label="绑定字段"
                      @change="assignConditions(item, [])"
                    >
                      <option
                        v-for="f in dataset.fields"
                        :key="f.label"
                        :value="f.label"
                      >
                        {{ f.label }} ·
                        {{ f.role === "number" ? "度量" : "维度" }}
                      </option>
                    </select></label
                  >
                  <label
                    >业务域<input
                      v-model="item.domain"
                      list="term-paths"
                      aria-label="业务域"
                      @input="branch = ''"
                      maxlength="74"
                      placeholder="例如，供应链/仓储"
                    /><small v-if="item.domain && pathError(item.domain)">{{
                      pathError(item.domain)
                    }}</small></label
                  >
                  <label
                    >业务对象<input
                      v-model="item.objectName"
                      maxlength="32"
                      placeholder="例如，库存批次"
                  /></label>
                </div>
                <label
                  >同义词 <small>可选，逗号分隔，最多 10 个</small
                  ><input
                    aria-label="术语同义词"
                    :key="index"
                    :value="aliasText"
                    placeholder="例如，高值库存，重点库存金额"
                    @input="aliases"
                /></label>
                <label
                  >业务释义<input
                    maxlength="160"
                    v-model="item.description"
                    placeholder="说明口径和适用范围，授权读者可见"
                /></label>
                <TermGuide
                  editing
                  :guide="item.guide"
                  :suggested="item.name ? example(item, dataset.fields) : ''"
                  @update="item.guide = $event"
                />
                <TermConditions
                  v-if="numeric && dims.length"
                  :term="item"
                  :dims="dims"
                  :options="state?.options"
                  @update="assignConditions(item, $event)"
                />
              </template>
              <div v-else class="reading">
                <p>{{ item.description }}</p>
                <div>
                  <small>同义词</small> {{ item.aliases.join("、") || "无" }}
                </div>
                <div><small>字段与条件</small> {{ rule(item) }}</div>
                <TermGuide v-if="item.guide" :guide="item.guide" />
                <div v-else>
                  <small>示例问法</small> {{ example(item, dataset.fields) }}
                </div>
              </div>
              <TermLineage
                v-if="state.lineage"
                :data="state.lineage"
                :terms="rows"
                :index="index"
                @jump="
                  branch = '';
                  index = $event;
                  query = '';
                "
              />
            </template>
            <p v-else-if="rows.length">
              未找到匹配术语，请切换业务域或清空搜索。
            </p>
            <p v-else>当前没有术语，审核通过后将仅支持按原字段提问。</p>
            <div class="trial" v-if="mode !== 'live'">
              <div class="dsbar">
                <h3>
                  <Play :size="16" />{{
                    editing ? "发布前试问" : "送审时的试问"
                  }}
                </h3>
                <button
                  v-if="editing && item?.name"
                  @click="question = example(item, dataset.fields)"
                >
                  使用当前术语
                </button>
              </div>
              <div class="testbox" v-if="editing">
                <input
                  v-model="question"
                  aria-label="词典试问"
                  placeholder="例如，按库房统计重点货值"
                  maxlength="120"
                  @keydown.enter.prevent="run(test)"
                />
                <button
                  :disabled="
                    !question.trim() || !allowed(cat, 'definition:preview')
                  "
                  @click="run(test)"
                >
                  试问
                </button>
              </div>
              <p v-else>{{ question }}</p>
              <template v-if="result">
                <div class="out">
                  <b>{{ result.total ?? "无有效数值" }}</b>
                  {{ result.measure }} ·
                  {{
                    result.op === "metric"
                      ? "指标"
                      : result.op === "count"
                        ? "计数"
                        : operations[result.op]
                  }}
                  · 命中 {{ result.rows }} 行
                </div>
                <div class="hits" v-for="hit in result.hits" :key="hit.word">
                  {{ hit.word }} <ArrowRight :size="14" /> {{ rule(hit.term) }}
                </div>
                <div v-if="result.group" class="examples">
                  <span
                    v-for="g in result.groups.slice(0, 6)"
                    :key="JSON.stringify(g.label)"
                    >{{ g.label ?? "空值" }} {{ g.value ?? "—" }}</span
                  ><small v-if="result.groups.length > 6">仅展示前 6 组</small>
                </div>
                <TermImpact
                  v-if="impact"
                  :impact="impact"
                  :answer="result"
                  :review="mode === 'review'"
                />
                <TermTrials v-if="trials?.length" :trials="trials" />
              </template>
              <p v-else>
                试问将检查整版词典。修改内容后需重新试问。清空词典时可用“记录数”验证。
              </p>
            </div>
          </div>
        </section>
        <section v-if="mode !== 'live'" class="diff">
          <h3>相对生效版的变更 · {{ changes.length }}</h3>
          <div v-for="d in changes" :key="d.name" class="change">
            <strong>{{ d.status }} · {{ d.name || "未命名" }}</strong>
            <div v-for="(t, i) in [d.old, d.current]" :key="i">
              <small>{{ i ? "本次" : "生效" }}</small>
              <template v-if="t"
                ><b>{{ rule(t) }}</b
                ><small>{{
                  [t.domain, t.objectName, ...t.aliases].join(" · ")
                }}</small
                >{{ t.description }}<TermGuide :guide="t.guide" /></template
              ><span v-else>—</span>
            </div>
          </div>
        </section>
        <section v-if="editing" class="dsfoot">
          <button @click="show('live')">退出编辑</button>
          <div class="row">
            <button @click="run(() => save('draft'), '私人草稿已保存')">
              保存草稿
            </button>
            <button
              class="primary"
              :disabled="!trial || !changes.length"
              @click="
                run(
                  () => save('submit'),
                  '已提交，请由另一位获授权的审核人复核',
                )
              "
            >
              <Send :size="15" />提交复核
            </button>
          </div>
        </section>
        <section v-else-if="mode === 'review' && pending" class="decision">
          <p>
            提交于 {{ time(pending.time) }} ·
            {{
              pending.author === cat.user
                ? "本人提交，等待其他人复核"
                : "由数据集创建者提交"
            }}
          </p>
          <template v-if="canReview">
            <label
              >复核意见<input
                v-model="reason"
                maxlength="160"
                placeholder="退回时请填写需要修改的内容"
            /></label>
            <div class="row">
              <button :disabled="!reason.trim()" @click="decide(false)">
                退回修改
              </button>
              <button class="primary" @click="decide(true)">
                <Check :size="15" />通过并发布
              </button>
            </div>
          </template>
        </section>
        <section v-if="state.history?.length" class="past">
          <h3><History :size="16" />最近复核</h3>
          <details v-for="h in state.history" :key="h.id">
            <summary>
              {{ h.state }} · {{ time(h.reviewed || h.time) }} ·
              {{ h.form.terms.length }} 条术语
            </summary>
            <p>
              {{ h.form.question }} → {{ h.sample?.total ?? "无有效数值" }} ·
              {{ h.reason || "无附加意见" }}
            </p>
            <p v-if="h.recovery">
              恢复自 {{ time(h.recovery.published) }} 发布版 ·
              {{ h.recovery.reason }}
            </p>
            <div v-for="t in h.form.terms" :key="t.name">
              {{ t.name }} → {{ rule(t) }} · {{ t.description
              }}<TermGuide :guide="t.guide" />
            </div>
          </details>
        </section>
      </template>
    </fieldset>
  </div>
</template>
<style scoped>
.voc .row {
  gap: 8px;
}
.voc .workspace {
  display: grid;
  grid-template-columns: minmax(220px, 28%) minmax(0, 1fr);
  padding: 0;
  overflow: visible;
}
aside,
.right,
.intro {
  padding: 22px;
  min-width: 0;
}
aside {
  border-right: 1px solid var(--edge);
}
.voc .find {
  width: 100%;
  margin-bottom: 14px;
}
.terms-list {
  display: grid;
  gap: 5px;
  max-height: 530px;
  overflow: auto;
}
.terms-list button {
  display: grid;
  justify-content: start;
  gap: 4px;
  padding: 11px 12px;
  text-align: left;
  white-space: normal;
  border: 1px solid transparent;
  overflow-wrap: anywhere;
}
.terms-list span {
  font-weight: 600;
}
button[aria-pressed="true"] {
  color: var(--green);
  background: var(--tint);
  border-color: var(--tint);
}
.intro {
  max-width: 580px;
  display: grid;
  justify-items: center;
  gap: 14px;
  text-align: center;
  margin: 50px auto;
}
.intro svg,
.voc .out b {
  color: var(--green);
}
.banner,
.tabs,
.examples,
.hits,
.testbox {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.tabs {
  margin: 15px 0;
}
.banner,
.trial {
  background: var(--tint);
  padding: 16px;
  border-radius: 10px;
}
.banner button {
  margin-left: auto;
}
.voc .grid {
  gap: 0 16px;
}
.voc .testbox input {
  margin: 0;
  flex: 1;
  min-width: 130px;
}
.trial p {
  margin: 12px 0 0;
}
.voc .out {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
  margin: 14px 0 8px;
}
.voc .out b {
  font-size: 25px;
}
.examples {
  margin-top: 10px;
}
.examples span {
  background: var(--panel);
  padding: 4px 8px;
  border-radius: 5px;
}
.reading div {
  border-top: 1px solid var(--edge);
  padding: 12px 0;
}
.reading small {
  display: inline-block;
  min-width: 110px;
}
.voc .change {
  display: grid;
  grid-template-columns: 24% 1fr 1fr;
  gap: 16px;
  border-top: 1px solid var(--edge);
  padding: 14px 0 0;
  margin-top: 14px;
}
.change strong {
  align-self: start;
}
.voc .change div {
  display: grid;
  gap: 4px;
  align-content: start;
}
.past details {
  margin-top: 12px;
}
.past summary {
  cursor: pointer;
  color: var(--green);
}
@media (max-width: 950px) {
  .voc .workspace,
  .voc .change {
    grid-template-columns: minmax(0, 1fr);
  }
  aside {
    border-right: none;
    border-bottom: 1px solid var(--edge);
  }
  .terms-list {
    max-height: 172px;
    grid-template-columns: repeat(auto-fit, minmax(min(170px, 100%), 1fr));
  }
  aside,
  .right {
    padding: 16px;
  }
  .voc .grid {
    grid-template-columns: 1fr;
  }
}
</style>
