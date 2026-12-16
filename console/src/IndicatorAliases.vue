<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { X } from "lucide-vue-next";
import { readAliases } from "./indicators";
const props = defineProps<{
  aliases?: string[];
  name: string;
  axis?: string;
}>();
const emit = defineEmits<{ change: [words: string[]] }>();
const input = ref((props.aliases || []).join("；"));
const words = computed(() => readAliases(input.value));
const problem = computed(() => {
  const seen = new Set([props.name]);
  if (words.value.length > 10) return "最多 10 个同义词，请减少后再试算";
  for (const word of words.value) {
    if (seen.has(word)) return "「" + word + "」与名称或同义词重复";
    if (!/^[\p{L}\p{N}_（）()·%\-]{1,32}$/u.test(word))
      return "每个叫法限 32 字，请去掉空格或特殊符号";
    seen.add(word);
  }
  return "";
});
watch(words, (value) => emit("change", value), { flush: "sync" });
function remove(i: number) {
  input.value = words.value.filter((_, index) => index !== i).join("；");
}
</script>
<template>
  <div class="alias-input">
    <label>
      <span
        >指标同义词 <small>选填 · {{ words.length }} / 10</small></span
      >
      <input
        v-model="input"
        aria-label="指标同义词"
        placeholder="例如，每件均价；单位库存成本"
        aria-describedby="alias-guide"
        :aria-invalid="!!problem"
        maxlength="640"
      />
    </label>
    <small id="alias-guide"
      >用逗号或分号分隔，发布后按同一公式和权限查询。</small
    >
    <div v-if="words.length" class="chips">
      <button
        type="button"
        v-for="(word, i) in words"
        :key="i"
        :aria-label="'移除同义词 ' + word"
        @click="remove(i)"
      >
        {{ word }}<X :size="14" />
      </button>
    </div>
    <p v-if="problem" role="status">{{ problem }}</p>
    <small v-else-if="words.length && name" class="sample"
      >问法示例　{{ axis ? "按" + axis + "统计" : "" }}{{ words[0] }} →
      {{ name }}</small
    >
  </div>
</template>
<style scoped>
.alias-input {
  margin-top: 14px;
  display: grid;
  gap: 7px;
  overflow-wrap: anywhere;
}
.alias-input label {
  margin: 0;
}
.alias-input span {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.alias-input small {
  font-size: 13px;
  color: var(--muted);
  font-weight: 400;
}
.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.chips button {
  color: var(--green);
  background: var(--tint);
  font-size: 13px;
  padding: 5px 8px;
  max-width: 100%;
  white-space: normal;
  overflow-wrap: anywhere;
}
.chips button:hover {
  border-color: var(--green);
}
.alias-input .sample {
  color: var(--green);
}
.alias-input p {
  margin: 0;
  color: var(--danger, #b54222);
}
</style>
