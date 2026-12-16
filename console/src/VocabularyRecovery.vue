<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { askDiscard, afterLeave } from "./leave";
import TermGuide from "./TermGuide.vue";
import { computed, onMounted, ref } from "vue";
import {
  ArrowLeft,
  ChevronLeft,
  ChevronRight,
  History,
  Send,
  ArrowRight,
} from "lucide-vue-next";
import { api, run } from "./api";
import { time } from "./sources/model";
import {
  different,
  rule,
  replayValue,
  type Workspace,
  type Comparison,
} from "./vocabulary";
const confirmAction = useConfirmation();
const props = defineProps<{
  first: string;
  state: Workspace;
  path: string;
  reload: () => Promise<void>;
}>();
defineEmits<{ close: [] }>();
const view = ref<Comparison>();
const newer = ref<string[]>([]);
const reason = ref("");
const filter = ref("全部");
const changes = computed(() =>
  different(props.state.live.terms, view.value?.terms ?? []),
);
const visible = computed(() =>
  changes.value.filter(
    (x) => filter.value === "全部" || filter.value === x.status,
  ),
);
const version = computed(
  () => props.state.live.version - newer.value.length - 1,
);
const issue = computed(() => {
  if (props.state.pending) return "已有待复核申请。请先完成复核。";
  if (props.state.draft) return "已有私人草稿。请先处理草稿，恢复不会覆盖它。";
  if (!view.value?.target.answer)
    return "目标版本未通过重算，请核对字段和术语。";
  if (!changes.value.length) return "两个版本的术语内容相同，无需恢复。";
  return "";
});
function canLeave() {
  return (
    !reason.value.trim() ||
    askDiscard("恢复原因", "离开后，填写的恢复原因将丢失。恢复申请尚未提交。")
  );
}
defineExpose({ canLeave });
function request(id: string) {
  return { version: props.state.version, base: props.state.live.id, id };
}
async function compare(id: string, stack: string[]) {
  if (!id || !(await canLeave())) return;
  run(async () => {
    const data = await api<Comparison>(props.path, {
      ...request(id),
      action: "compare",
    });
    newer.value = stack;
    reason.value = "";
    filter.value = "全部";
    view.value = data;
  });
}
onMounted(() => compare(props.first, []));
async function submit() {
  const data = view.value;
  if (!data || issue.value || !reason.value.trim()) return;
  const removed = changes.value.filter((x) => x.status === "移除").length;
  if (
    !(await confirmAction(
      "提交词典恢复申请",
      "提交第 " +
        version.value +
        " 版的整版恢复申请？审核通过后将替换生效词典，移除 " +
        removed +
        " 条当前术语。",
      "提交恢复",
      "warning",
    ))
  )
    return;
  run(async () => {
    await api(props.path, {
      ...request(data.id),
      action: "submit",
      stamp: data.stamp,
      reason: reason.value.trim(),
    });
    reason.value = "";
    await props.reload();
  }, "恢复申请已提交，请等待其他人复核");
}
</script>
<template>
  <div class="recovery">
    <section>
      <div class="dsbar">
        <h2><History :size="18" />发布版本对比</h2>
        <button @click="afterLeave(canLeave(), () => $emit('close'))">
          <ArrowLeft :size="15" />返回词典
        </button>
      </div>
      <div v-if="view" class="browse">
        <div>
          <b>目标 · 第 {{ version }} 版</b
          ><small
            >{{ time(view.published) }} 发布 ·
            {{ view.terms.length }} 条术语</small
          >
        </div>
        <div class="row">
          <button
            :disabled="!view.prior"
            @click="compare(view.prior, [...newer, view.id])"
          >
            <ChevronLeft :size="15" />更早一版
          </button>
          <button
            :disabled="!newer.length"
            @click="compare(newer[newer.length - 1] || '', newer.slice(0, -1))"
          >
            较新一版<ChevronRight :size="15" />
          </button>
        </div>
      </div>
      <button v-else @click="compare(first, [])">重新加载历史</button>
    </section>
    <template v-if="view">
      <section>
        <h3>
          原试问重算 <span>{{ view.question }}</span>
        </h3>
        <div class="pair">
          <div
            v-for="(side, i) in [view.active, view.target]"
            :key="i"
            class="value"
          >
            <small>{{
              i
                ? "恢复后 · 取自第 " + version + " 版"
                : "当前生效 · 第 " + state.live.version + " 版"
            }}</small>
            <strong :class="{ unavailable: !side.answer }">{{
              replayValue(side)
            }}</strong>
            <small v-if="side.answer"
              >{{ side.answer.measure }} · 命中 {{ side.answer.rows }} 行
              {{
                side.answer.group ? " · 按" + side.answer.group + "分组" : ""
              }}</small
            >
          </div>
        </div>
        <small
          >两侧均使用当前数据集 v{{
            state.version
          }}
          的同一份数据。恢复只改变词典，数据与指标保持原样。</small
        >
      </section>
      <section>
        <div class="dsbar">
          <h3>
            整版恢复影响 <ArrowRight :size="15" /> {{ changes.length }} 条变更
          </h3>
          <div class="row" role="group" aria-label="筛选术语变更">
            <button
              v-for="v in ['全部', '新增', '修改', '移除']"
              :key="v"
              :aria-pressed="filter === v"
              @click="filter = v"
            >
              {{ v }}
              {{
                v === "全部"
                  ? changes.length
                  : changes.filter((x) => x.status === v).length
              }}
            </button>
          </div>
        </div>
        <details
          v-for="(d, i) in visible"
          :key="view.id + d.name"
          :open="i === 0"
        >
          <summary>
            <span :class="{ remove: d.status === '移除' }">{{ d.status }}</span
            >{{ d.name }}
          </summary>
          <div class="pair">
            <div v-for="(term, j) in [d.old, d.current]" :key="j">
              <small>{{ j ? "恢复后" : "当前生效" }}</small>
              <template v-if="term"
                ><b>{{ rule(term) }}</b
                ><small>{{ term.domain }} · {{ term.objectName }}</small
                ><small>同义词　{{ term.aliases.join("、") || "无" }}</small
                >{{ term.description }}<TermGuide :guide="term.guide"
              /></template>
              <span v-else>此版本未收录</span>
            </div>
          </div>
        </details>
        <p v-if="!visible.length">当前没有符合条件的术语变更。</p>
      </section>
      <section class="send">
        <p v-if="issue">{{ issue }}</p>
        <template v-else>
          <label
            >恢复原因<input
              v-model="reason"
              maxlength="160"
              placeholder="说明恢复哪些业务口径及原因"
          /></label>
          <div class="dsbar">
            <small
              >提交后由另一位审核人复核。通过后发布为第
              {{ state.live.version + 1 }} 版。</small
            >
            <button class="primary" :disabled="!reason.trim()" @click="submit">
              <Send :size="15" />提交恢复申请
            </button>
          </div>
        </template>
      </section>
    </template>
  </div>
</template>
<style scoped>
.recovery {
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.recovery .dsbar,
.recovery .row,
.browse,
h3 {
  flex-wrap: wrap;
  gap: 10px;
}
.browse {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-top: 1px solid var(--edge);
  padding-top: 16px;
  margin-top: 16px;
}
.recovery small {
  display: block;
  color: var(--muted);
  margin: 4px 0;
}
.pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  margin: 14px 0;
}
.pair > div {
  padding: 12px 16px;
  background: var(--bg);
  border-radius: 7px;
}
.pair > div + div,
button[aria-pressed="true"] {
  background: var(--tint);
}
button[aria-pressed="true"],
.value + div strong,
h3 span {
  color: var(--green);
}
.value strong {
  font-size: 24px;
}
.value strong.unavailable {
  font-size: 14px;
  color: var(--muted);
}
.recovery details {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--edge);
}
summary {
  cursor: pointer;
  font-weight: 600;
}
summary span {
  color: var(--green);
  margin: 0 12px;
  font-size: 13px;
}
summary span.remove {
  color: var(--danger, #b54040);
}
.recovery .send input {
  margin: 8px 0 14px;
}
@media (max-width: 720px) {
  .pair {
    grid-template-columns: 1fr;
  }
  .recovery .dsbar,
  .browse {
    align-items: stretch;
    flex-direction: column;
  }
  .recovery .row {
    gap: 6px;
  }
  .recovery .row button {
    padding: 6px 9px;
  }
}
</style>
