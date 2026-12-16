<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { computed, ref } from "vue";
import {
  History,
  X,
  Search,
  Trash2,
  ArrowRight,
  CornerDownRight,
  RotateCw,
} from "lucide-vue-next";
import { api, busy } from "./api";
import { ancestry, summary, type RecentStep } from "./salesHistory";
const confirmAction = useConfirmation();
const props = defineProps<{ hasDraft: boolean }>();
const emit = defineEmits<{ resume: [id: string] }>();
const modal = ref<HTMLDialogElement>();
const entries = ref<RecentStep[]>([]);
const batch = ref("");
const pending = ref(false);
const problem = ref("");
const query = ref("");
const selected = ref("");
const filtered = computed(() =>
  entries.value.filter((i) =>
    summary(i).toLowerCase().includes(query.value.trim().toLowerCase()),
  ),
);
const item = computed(
  () =>
    filtered.value.find((e) => e.id === selected.value) || filtered.value[0],
);
const path = computed(() => ancestry(entries.value, item.value));
function time(step: RecentStep) {
  return new Date(step.at).toLocaleString("zh-CN", {
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  });
}
async function load(action = "list", parent?: string) {
  if (pending.value) return;
  pending.value = true;
  problem.value = "";
  entries.value = [];
  try {
    const v = await api<{ items: RecentStep[]; batch?: string }>(
      "ask?recent=" + action,
      { parent },
    );
    entries.value = v.items;
    batch.value = v.batch || "";
  } catch (error) {
    problem.value = error instanceof Error ? error.message : "无法加载记录";
  } finally {
    pending.value = false;
  }
}
function open() {
  selected.value = "";
  query.value = "";
  modal.value?.showModal();
  void load();
}
function close() {
  modal.value?.close();
  entries.value = [];
}
async function resume(id: string) {
  if (
    props.hasDraft &&
    !(await confirmAction(
      "替换未发送的问题",
      "恢复历史步骤将覆盖输入框中的问题，当前未发送的文字会丢失。",
      "替换并恢复",
      "warning",
    ))
  )
    return;

  close();
  emit("resume", id);
}
async function remove(all: boolean) {
  if (
    !(await confirmAction(
      all ? "清空销售查询历史" : "删除查询步骤",
      all
        ? "将清空你近 24 小时的全部销售查询记录，包括搜索结果以外的记录。已保存看板和当前会话不受影响。"
        : "删除后无法再通过这一步回溯。其他步骤和已保存看板会保留。",
      all ? "清空历史" : "删除此步",
      "danger",
    ))
  )
    return;
  const id = item.value?.id;
  query.value = "";
  selected.value = "";
  void load(all ? "clear" : "remove", all ? undefined : id);
}
</script>
<template>
  <button :disabled="busy" @click="open"><History :size="16" />最近查询</button>
  <dialog
    ref="modal"
    aria-labelledby="sales-recent-heading"
    @cancel.prevent="!pending && close()"
  >
    <header>
      <div>
        <h2 id="sales-recent-heading">最近查询</h2>
        <small>销售流水 · 仅自己可见 · 近 24 小时内最近 80 步</small>
      </div>
      <button aria-label="关闭最近查询" :disabled="pending" @click="close">
        <X :size="18" />
      </button>
    </header>
    <div class="recent-body" :aria-busy="pending">
      <div class="recent-list">
        <label
          ><Search :size="16" /><input
            autofocus
            aria-label="搜索销售历史"
            v-model="query"
            type="search"
            placeholder="搜索指标、区域、渠道或分组"
            maxlength="120"
        /></label>
        <div class="recent-entries">
          <button
            v-for="s of filtered"
            :key="s.id"
            :aria-pressed="s.id === item?.id"
            @click="selected = s.id"
          >
            <span
              ><b>{{ s.title }}</b
              ><time>{{ time(s) }}</time></span
            >
            <small
              ><CornerDownRight v-if="s.previous" :size="13" />{{
                [s.plan.region, s.plan.channel, s.group]
                  .filter(Boolean)
                  .join(" · ")
              }}</small
            >
          </button>
          <p v-if="!filtered.length" role="status">
            {{
              pending
                ? "正在核对权限…"
                : problem ||
                  (entries.length ? "没有匹配的记录" : "暂无可恢复的销售查询")
            }}
          </p>
        </div>
      </div>
      <div class="recent-detail">
        <template v-if="item">
          <small>查询条件</small>
          <h2>{{ item.title }}</h2>
          <dl>
            <dt>区域</dt>
            <dd>{{ item.plan.region || "全部授权区域" }}</dd>
            <dt>渠道</dt>
            <dd>{{ item.plan.channel || "未按渠道筛选" }}</dd>
            <dt>分组</dt>
            <dd>{{ item.group }}</dd>
            <dt>批次</dt>
            <dd>{{ batch }}</dd>
          </dl>
          <h3>追问路径 · {{ path.length }} 步</h3>
          <ol>
            <li v-for="(step, index) in path" :key="step.id">
              <button
                @click="resume(step.id)"
                :aria-label="'恢复第 ' + (index + 1) + ' 步'"
              >
                <i>{{ index + 1 }}</i
                ><span>{{ summary(step) }}</span
                ><ArrowRight :size="14" />
              </button>
            </li>
          </ol>
        </template>
        <div v-else class="hint">
          <History :size="28" />
          <span
            >只保留查询条件，不保存原话和结果。权限、批次或口径变化后，旧记录不会显示。</span
          >
          <button v-if="problem" @click="load()">
            <RotateCw :size="15" />重试
          </button>
        </div>
      </div>
    </div>
    <footer>
      <button
        class="clear"
        :disabled="pending || !!problem"
        @click="remove(true)"
      >
        清空历史
      </button>
      <button :disabled="!item" @click="remove(false)">
        <Trash2 :size="15" />删除此步
      </button>
      <button
        class="primary"
        :disabled="!item"
        @click="item && resume(item.id)"
      >
        重新计算<ArrowRight :size="16" />
      </button>
    </footer>
  </dialog>
</template>
<style scoped>
dialog {
  width: min(900px, 96vw);
  max-width: 96vw;
  max-height: 94dvh;
  overflow: hidden;
  padding: 0;
  border: none;
  border-radius: 14px;
  background: var(--panel);
  color: var(--ink);
  box-shadow: 0 20px 80px #10223845;
}
dialog[open] {
  display: flex;
  flex-direction: column;
}
dialog::backdrop {
  background: #0f203865;
}
header,
footer,
button,
label,
.recent-entries span,
.recent-entries small {
  display: flex;
  gap: 8px;
  align-items: center;
}
header,
footer {
  padding: 18px 22px;
}
header {
  justify-content: space-between;
  border-bottom: 1px solid var(--edge);
}
header h2 {
  margin: 0 0 3px;
}
header button,
.clear,
li button,
.recent-entries button {
  border: none;
  background: transparent;
}
footer {
  border-top: 1px solid var(--edge);
}
.clear {
  margin-right: auto;
  color: var(--muted);
}
.recent-body {
  display: grid;
  grid-template-columns: 42% 1fr;
  min-height: 0;
  height: min(480px, 66dvh);
  overflow-wrap: anywhere;
}
.recent-list {
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-right: 1px solid var(--edge);
  padding: 16px;
}
label {
  position: relative;
  margin: 0 0 12px;
}
label svg {
  position: absolute;
  left: 12px;
  color: var(--muted);
}
.recent-list input[type="search"] {
  width: 100%;
  margin: 0;
  padding-left: 36px;
}
.recent-entries,
.recent-detail {
  overflow: auto;
  min-height: 0;
}
.recent-entries button {
  width: 100%;
  margin-bottom: 4px;
  flex-direction: column;
  align-items: stretch;
  gap: 5px;
  padding: 13px;
  text-align: left;
  white-space: normal;
}
.recent-entries span {
  justify-content: space-between;
  flex-wrap: wrap;
}
time {
  font-size: 12px;
  color: var(--muted);
}
.recent-entries button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
}
.recent-entries button:hover,
li button:hover {
  background: var(--bg);
}
.recent-detail {
  padding: 22px 26px;
}
.recent-detail h2 {
  margin: 5px 0 14px;
}
dl {
  display: grid;
  grid-template-columns: 56px 1fr;
  gap: 8px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--edge);
}
dt {
  color: var(--muted);
}
dd {
  margin: 0;
}
h3 {
  font-size: 14px;
  margin-bottom: 6px;
}
ol {
  list-style: none;
  margin: 0;
  padding: 0;
}
li button {
  text-align: left;
  padding: 8px 0;
  width: 100%;
  white-space: normal;
}
li span {
  flex: 1;
}
i {
  font-style: normal;
  background: var(--bg);
  border-radius: 50%;
  flex: none;
  width: 24px;
  line-height: 24px;
  text-align: center;
}
li:last-child i {
  color: white;
  background: var(--accent);
}
.hint {
  display: grid;
  height: 100%;
  align-content: center;
  justify-items: center;
  text-align: center;
  gap: 16px;
  color: var(--muted);
}
@media (max-width: 680px) {
  .recent-body {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: 40% 60%;
    height: 70dvh;
  }
  .recent-list {
    border: none;
    border-bottom: 1px solid var(--edge);
    padding: 10px 12px;
  }
  .recent-detail {
    padding: 12px 16px;
  }
  header,
  footer {
    padding: 12px;
    gap: 4px;
  }
  footer button {
    font-size: 13px;
    padding: 8px 5px;
  }
}
</style>
