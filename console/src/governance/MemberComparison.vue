<script setup lang="ts">
import { computed } from "vue";
import { ArrowRight, UsersRound } from "lucide-vue-next";
import { memberChanges, verdict, type MemberReport } from "./scopes";
const props = defineProps<{ members: MemberReport[]; labels: string[] }>();
const items = computed(() =>
  props.members.map((m) => ({ ...m, ...memberChanges(m, props.labels) })),
);
</script>
<template>
  <div class="comparison">
    <h3><UsersRound :size="16" />成员范围变化 · {{ items.length }} 人</h3>
    <article v-for="m in items" :key="m.target.key">
      <div class="who">
        <b>{{ m.target.name }}</b
        ><small>{{ m.target.code || m.target.key }}</small>
      </div>
      <div class="pairing">
        <div>
          <small>当前</small><strong>{{ verdict(m.before) }}</strong>
        </div>
        <ArrowRight :size="15" />
        <div>
          <small>应用后</small><strong>{{ verdict(m.after) }}</strong>
        </div>
      </div>
      <div class="counts">
        <span>新增 {{ m.added }} 行</span><span>收回 {{ m.removed }} 行</span>
      </div>
      <small
        >{{ m.after.source }} · {{ m.globalReason
        }}<template v-if="m.minimum">
          · 最小样本 {{ m.minimum }} 行</template
        ></small
      >
      <p v-if="m.after.reasons.length">{{ m.after.reasons.join("、") }}</p>
      <details :open="items.length === 1">
        <summary>
          字段变化 {{ m.fields.length }} · 指标与术语变化
          {{ m.definitions.reduce((sum, row) => sum + row.items.length, 0) }}
        </summary>
        <div v-for="f in m.fields" :key="f.name" class="field">
          <b>{{ f.name }}</b
          ><span>{{ f.from }} → {{ f.to }}</span>
        </div>
        <div v-for="d in m.definitions" :key="d.title" class="definition">
          <b>{{ d.title }}</b> {{ d.items.join("、") }}
        </div>
        <small v-if="!m.fields.length && !m.definitions.length"
          >字段、指标和术语范围保持不变。</small
        >
        <small v-if="m.before.reasons.length"
          >原范围 · {{ m.before.reasons.join("、") }}</small
        >
      </details>
    </article>
  </div>
</template>
<style scoped>
.comparison {
  min-width: 0;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
  margin: 18px 0;
}
.comparison h3,
.who,
.counts,
.field {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.comparison h3 {
  margin-bottom: 10px;
}
.comparison article {
  border-top: 1px solid var(--edge);
  padding: 14px 0;
}
.who b {
  font-size: 15px;
}
.comparison small {
  line-height: 1.6;
  display: block;
}
.pairing {
  display: grid;
  align-items: center;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  gap: 10px;
  margin: 10px 0;
  padding: 10px;
  background: var(--bg);
  border-radius: 7px;
}
.pairing div:last-child,
.counts span:first-child,
summary {
  color: var(--green);
}
.counts {
  margin-bottom: 7px;
  font-size: 13px;
}
.counts span + span {
  padding-left: 9px;
  border-left: 1px solid var(--edge);
}
article p {
  color: #9e5408;
  margin: 6px 0;
}
details {
  margin-top: 8px;
  font-size: 13px;
}
summary {
  cursor: pointer;
  line-height: 1.8;
}
.field,
.definition {
  margin: 7px 0;
}
.field {
  justify-content: space-between;
}
</style>
