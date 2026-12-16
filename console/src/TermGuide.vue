<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { BookOpen, Plus, Trash2 } from "lucide-vue-next";
import type { Guide } from "./vocabulary";
const confirmAction = useConfirmation();
const props = defineProps<{
  editing?: boolean;
  guide?: Guide;
  suggested?: string;
}>();
const emit = defineEmits<{ update: [guide?: Guide] }>();
function add() {
  emit("update", {
    owner: "",
    question: props.suggested || "",
    counterexample: "",
  });
}
function modify(key: keyof Guide, event: Event) {
  if (props.guide)
    emit("update", {
      ...props.guide,
      [key]: (event.target as HTMLInputElement).value,
    });
}
async function remove() {
  if (
    await confirmAction(
      "移除术语使用说明",
      "将移除本条术语的负责人、示例问法和反例。提交并复核通过后生效。",
      "移除说明",
      "danger",
    )
  )
    emit("update");
}
</script>
<template>
  <div v-if="editing" class="guide-edit">
    <div class="heading">
      <strong><BookOpen :size="16" />使用说明</strong
      ><button type="button" class="link" v-if="!guide" @click="add">
        <Plus :size="14" />添加使用说明</button
      ><button type="button" class="link" v-else @click="remove">
        <Trash2 :size="14" />移除使用说明
      </button>
    </div>
    <template v-if="guide">
      <small
        >完整范围读者可见。请填写业务联系人或团队名，避免填写联系方式和明细数据。</small
      >
      <div class="questions">
        <label
          >负责人<input
            :value="guide.owner"
            @input="modify('owner', $event)"
            maxlength="32"
            placeholder="例如，仓储组"
        /></label>
        <label
          >示例问法<input
            :value="guide.question"
            @input="modify('question', $event)"
            maxlength="120"
            placeholder="按库房统计高值库存"
        /></label>
      </div>
      <label
        >反例<input
          :value="guide.counterexample"
          @input="modify('counterexample', $event)"
          maxlength="160"
          placeholder="例如，查询商品件数时请使用库存量"
      /></label>
      <small>试问会检查示例能否命中本条术语。反例仅用于解释适用范围。</small>
    </template>
    <small v-else
      >可指定负责人、可直接提问的示例和不适用的场景。未指定时使用自动问句。</small
    >
  </div>
  <span class="guide-copy" v-else-if="guide">
    <span><small>负责人</small>{{ guide.owner }}</span>
    <span><small>示例问法</small>{{ guide.question }}</span>
    <span><small>反例</small>{{ guide.counterexample }}</span>
  </span>
</template>
<style scoped>
.guide-edit {
  border: 1px solid var(--edge);
  border-radius: 10px;
  padding: 12px 16px;
  margin: 14px 0;
  background: var(--bg);
}
.heading,
.heading strong {
  display: flex;
  align-items: center;
  gap: 8px;
}
.heading {
  justify-content: space-between;
  flex-wrap: wrap;
}
.heading strong {
  font-size: 14px;
}
.heading svg {
  color: var(--green);
}
.questions {
  display: grid;
  grid-template-columns: minmax(115px, 1fr) minmax(0, 2fr);
  gap: 14px;
}
.guide-edit input {
  margin-bottom: 4px;
}
.guide-edit small {
  display: block;
  line-height: 1.65;
}
.guide-copy {
  display: grid;
  gap: 5px;
  margin-top: 8px;
  font-size: 13px;
  overflow-wrap: anywhere;
}
.guide-copy > span {
  display: grid;
  grid-template-columns: 58px minmax(0, 1fr);
  align-items: baseline;
  gap: 6px;
}
.guide-copy small {
  font-size: 12px;
  white-space: nowrap;
}
@media (max-width: 640px) {
  .questions {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
