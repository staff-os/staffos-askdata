<script setup lang="ts">
import { computed } from "vue";
import { ListRestart, ArrowRight, TriangleAlert } from "lucide-vue-next";
import { binding, type Revision, type revisionPlan } from "./revisions";
import type { Spec } from "./datasets";
const props = defineProps<{
  plan?: ReturnType<typeof revisionPlan>;
  changes?: Revision[];
  current: Spec;
  prior: Spec;
  sourceName: (id: string) => string;
}>();
const emit = defineEmits<{ apply: [] }>();
const confirmed = defineModel<boolean>();
const count = computed(
  () => (props.plan?.candidates.length ?? 0) + (props.plan?.keys.length ?? 0),
);
</script>
<template>
  <div v-if="plan" class="restore-source">
    <div class="dsbar">
      <h3>
        <ListRestart :size="17" />{{
          plan.transfer ? "更换来源连接" : "连接版本变化"
        }}
      </h3>
      <button class="link" :disabled="!count" @click="emit('apply')">
        带入匹配配置
      </button>
    </div>
    <p>
      先核对当前对象和租户范围。只带入同名同类型的字段和完整关联键，不覆盖已选项。
    </p>
    <div class="restore-table" v-for="t in plan.tables" :key="t.id">
      <div>
        <b>{{ sourceName(t.id) }}</b> · v{{ t.before }} →
        <b v-if="t.id !== t.target">{{ sourceName(t.target) }} · </b>v{{
          t.after
        }}<small>当前对象 · {{ t.object }}</small>
      </div>
      <div>
        <span v-if="!t.ready" class="warning">请先探查字段并确认租户范围</span>
        <template v-else>
          <span v-if="t.proposals.length"
            >可带入 {{ t.proposals.length }} 个字段 ·
            {{ t.proposals.join("、") }}</span
          >
          <span v-if="t.selected.length" class="done"
            >已配置 · {{ t.selected.join("、") }}</span
          >
          <span v-if="t.manual.length" class="warning"
            >请在配置字段时核对 · {{ t.manual.join("、") }}</span
          >
          <span
            v-if="!t.manual.length && !t.proposals.length && !t.selected.length"
            >仅参与关联</span
          >
        </template>
      </div>
    </div>
    <div class="restore-table" v-for="e in plan.connections" :key="e.child">
      <div>{{ sourceName(e.parent) }} → {{ sourceName(e.child) }}</div>
      <span
        >原关联键 · <code>{{ e.description }}</code> · {{ e.state }}</span
      >
    </div>
    <small aria-live="polite"
      >待带入 {{ plan.candidates.length }} 个字段、{{
        plan.keys.length
      }}
      组关联键</small
    >
  </div>
  <div v-else-if="changes?.length" class="type-review revision-review">
    <h3><TriangleAlert :size="16" />核对连接换版</h3>
    <p>请确认当前连接仍指向预期的数据，尤其是租户范围和关联条件。</p>
    <div class="revision-item" v-for="r in changes" :key="r.source">
      <b>{{ sourceName(r.source) }} · v{{ r.before }} → v{{ r.after }}</b>
      <div class="comparison">
        <div>
          <small>原设置</small
          ><span
            v-for="(line, i) in binding(prior, r.source, sourceName)"
            :key="i"
            >{{ line }}</span
          >
        </div>
        <ArrowRight :size="16" />
        <div>
          <small>本次设置</small
          ><span
            v-for="(line, i) in binding(current, r.source, sourceName)"
            :key="i"
            >{{ line }}</span
          >
        </div>
      </div>
      <span v-if="r.kept.length">沿用定义 · {{ r.kept.join("、") }}</span>
      <span v-if="r.adjusted.length"
        >调整定义 · {{ r.adjusted.join("、") }}</span
      >
      <span v-if="r.removed.length" class="warning"
        >原业务名已移除 · {{ r.removed.join("、") }}</span
      >
    </div>
    <label
      ><input
        v-model="confirmed"
        type="checkbox"
      />已核对连接版本、租户范围和关联配置</label
    >
  </div>
</template>
<style scoped>
.restore-source {
  margin: 16px 0;
  padding: 14px 18px;
  border: 1px solid color-mix(in srgb, var(--green) 25%, var(--edge));
  border-radius: 10px;
  background: color-mix(in srgb, var(--tint) 50%, var(--panel));
  overflow-wrap: anywhere;
}
.restore-source p {
  margin: 6px 0 10px;
  font-size: 13px;
  color: var(--muted);
}
.restore-source small,
.restore-table span,
.revision-item span,
.revision-item small {
  display: block;
  line-height: 1.8;
}
.restore-table,
.revision-item {
  font-size: 13px;
  line-height: 1.8;
  overflow-wrap: anywhere;
  border-top: 1px solid var(--edge);
  padding: 10px 0;
}
.restore-table {
  display: grid;
  grid-template-columns: minmax(0, 30%) minmax(0, 1fr);
  gap: 18px;
}
.done {
  color: var(--green);
}
.comparison {
  display: grid;
  align-items: center;
  grid-template-columns: minmax(0, 1fr) 24px minmax(0, 1fr);
  gap: 14px;
  margin: 8px 0;
  background: var(--panel);
  border-radius: 6px;
  padding: 10px 14px;
}
@media (max-width: 740px) {
  .restore-table,
  .comparison {
    grid-template-columns: minmax(0, 1fr);
    gap: 6px;
  }
  .comparison > svg {
    display: none;
  }
  .restore-source {
    padding: 12px;
  }
}
</style>
