<script setup lang="ts">
import { History, ArrowRight, GitCompareArrows } from "lucide-vue-next";
import { busy } from "./api";
import { explain } from "./indicators";
import type { Output } from "./canvas";
const props = defineProps<{
  saved: Output;
  updated?: Output;
  author: boolean;
  filtered: boolean;
}>();
defineEmits<{ compare: []; adopt: []; cancel: [] }>();
function versions(index: number) {
  return [props.saved, props.updated]
    .map((data) => data?.widgets[index]?.answer)
    .filter((a) => !!a?.calculation);
}
</script>
<template>
  <section class="old-plans">
    <div class="intro">
      <History :size="19" /><b>按保存时的指标计算</b>
      <span>{{ saved.changes?.length }} 个组件使用历史版本</span>
      <button
        v-if="author && !updated"
        type="button"
        :disabled="busy || filtered"
        @click="$emit('compare')"
      >
        <GitCompareArrows :size="16" />对比新口径
      </button>
    </div>
    <small v-if="author && filtered"
      >清空联动后，可对比完整看板的新旧结果。</small
    >
    <small v-else
      >仍按当前数据权限重算。历史指标可以筛选和下钻，继续问数请使用新版。</small
    >
    <div class="versions" v-for="item in saved.changes" :key="item.index">
      <div class="names">
        <strong>{{ saved.widgets[item.index].title }}</strong>
        <span>{{ item.name }} v{{ item.version }}</span
        ><ArrowRight :size="14" />
        <span>当前 {{ item.current }} v{{ item.latest }}</span>
      </div>
      <div v-if="updated" class="comparison">
        <div v-for="(a, j) in versions(item.index)" :key="j">
          <template v-if="a?.calculation">
            <div class="numbers">
              <b
                >{{ j ? "当前口径" : "看板原口径" }} · v{{
                  a.calculation.plan.version
                }}</b
              ><span
                ><strong>{{ a.total ?? "—" }}</strong>
                {{ a.calculation.plan.rule.unit }}</span
              >
            </div>
            <p>{{ explain(a.calculation.plan) }}</p>
            <small>{{ a.calculation.plan.rule.description }}</small>
          </template>
        </div>
      </div>
    </div>
    <div v-if="updated" class="actions">
      <small>采用后保留布局，另存为新版本。共享需重新复核。</small>
      <button :disabled="busy" @click="$emit('cancel')">收起对比</button>
      <button class="primary" :disabled="busy" @click="$emit('adopt')">
        采用新口径编辑<ArrowRight :size="15" />
      </button>
    </div>
  </section>
</template>
<style scoped>
.old-plans {
  min-width: 0;
  margin: 16px 0;
  padding: 18px 20px;
  border: 1px solid var(--edge);
  border-radius: 12px;
  background: white;
  overflow-wrap: anywhere;
}
.intro,
.actions,
.names,
.numbers {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 12px;
}
.intro {
  color: var(--green);
  margin-bottom: 5px;
}
.intro span,
.names span {
  color: var(--muted);
  font-size: 13px;
}
.intro button {
  margin-left: auto;
}
.versions,
.actions {
  border-top: 1px solid var(--edge);
  padding-top: 12px;
  margin-top: 12px;
}
.names strong {
  font-size: 14px;
}
.comparison {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 305px), 1fr));
  gap: 12px;
  margin-top: 10px;
}
.comparison > div {
  font-size: 14px;
  padding: 16px;
  background: #f4f6f9;
  border-radius: 8px;
  min-width: 0;
}
.comparison > div + div {
  background: var(--tint);
}
.numbers {
  justify-content: space-between;
}
.numbers strong {
  font-size: 22px;
  font-variant-numeric: tabular-nums;
}
.comparison p {
  margin: 8px 0;
  color: var(--green);
}
.actions small {
  margin-right: auto;
}
@media (max-width: 580px) {
  .old-plans {
    padding: 12px;
  }
  .intro button {
    margin-left: 0;
  }
  .names strong {
    width: 100%;
  }
}
</style>
