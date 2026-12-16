<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  GitBranch,
  ChevronDown,
  ArrowUpRight,
  Database,
  FunctionSquare,
} from "lucide-vue-next";
import { type Term } from "./vocabulary";
import { time } from "./sources/model";
import { operations } from "./datasets";
import { type Lineage, affected, bindings, route, upstream } from "./lineage";

const props = defineProps<{ data: Lineage; terms: Term[]; index: number }>();
defineEmits<{ jump: [index: number] }>();
const active = ref(0),
  selected = ref("");
const roots = computed(() => bindings(props.terms[props.index]));
const nodes = computed(() =>
  upstream(props.data.fields, roots.value[active.value]?.field),
);
const focus = computed(
  () => nodes.value.find((n) => n.label === selected.value) ?? nodes.value[0],
);
const related = computed(() =>
  focus.value ? affected(props.terms, props.data.fields, focus.value) : [],
);
watch(
  [
    () => props.index,
    () => props.data,
    () => roots.value.map((r) => r.field).join("\n"),
  ],
  () => {
    active.value = 0;
    selected.value = "";
  },
);
</script>

<template>
  <details class="trace">
    <summary>
      <GitBranch :size="17" /><strong>字段追溯</strong
      ><span>数据集 v{{ data.version }}</span
      ><ChevronDown :size="16" />
    </summary>
    <div class="panel">
      <div class="meta">
        {{ time(data.time) }} 发布 · {{ data.rows }} 行 · {{ data.groups }} 组 ·
        <code :title="data.digest">{{ data.digest.slice(0, 12) }}</code>
      </div>
      <div class="choices" role="group" aria-label="追溯范围">
        <button
          type="button"
          v-for="(b, i) in roots"
          :key="i"
          :aria-pressed="active === i"
          @click="
            active = i;
            selected = '';
          "
        >
          {{ b.title }} · {{ b.text }}
        </button>
      </div>
      <p v-if="!nodes.length" role="status">本版没有绑定的字段，请重新选择。</p>
      <template v-else>
        <div class="trace-path">
          <div v-for="node in nodes" :key="node.label" class="step">
            <button
              type="button"
              class="node"
              :aria-pressed="focus.label === node.label"
              @click="selected = node.label"
            >
              <component
                :is="node.formula ? FunctionSquare : Database"
                :size="16"
              />
              <strong>{{ node.label }}</strong>
              <span>{{
                node.role === "number" && node.op
                  ? operations[node.op]
                  : node.role === "input"
                    ? "计算输入"
                    : "维度"
              }}</span>
            </button>
            <code v-if="node.formula" class="expression">{{
              node.formula
            }}</code>
            <template v-else>
              <div class="column">
                <code>{{ node.column }}</code> · {{ node.type || "类型未留档" }}
              </div>
              <div
                v-for="s in route(data.sources, node.source)"
                :key="s.id"
                class="origin"
              >
                <div v-if="s.parent" class="join">
                  <span
                    >{{ s.strict ? "必须匹配" : "允许缺失" }} ·
                    {{
                      s.pairs.map((p) => p.left + " → " + p.right).join("，")
                    }}</span
                  >
                  <span v-if="s.match"
                    >匹配 {{ s.match.matched }} · 缺失 {{ s.match.missing }} ·
                    上游缺失 {{ s.match.upstream }}</span
                  >
                </div>
                <div>
                  <b>{{ s.parent ? "关联表" : "主表" }}</b>
                  {{ s.identity?.name || "旧版未留档" }}
                  <code>{{ s.identity?.object }}</code>
                </div>
                <small
                  >连接 v{{ s.revision }}
                  {{ s.frozen ? "发布留档" : s.identity ? "同版核对" : "" }}
                  <strong v-if="!s.currentRevision"> · 已移除</strong>
                  <strong v-else-if="s.currentRevision !== s.revision">
                    · 已换版至 v{{ s.currentRevision }}</strong
                  >
                  <strong v-if="s.paused"> · 已暂停</strong></small
                >
              </div>
            </template>
          </div>
        </div>
        <div class="impact">
          <strong>{{ focus.label }} · 影响 {{ related.length }} 个术语</strong>
          <small>选择上方字段，查看当前词典中的引用</small>
          <button
            type="button"
            v-for="entry in related"
            :key="entry.index"
            :disabled="entry.index === index"
            @click="$emit('jump', entry.index)"
          >
            <b>{{ entry.name || "未命名" }}</b
            ><span>{{ entry.via }}</span>
            <small v-if="index === entry.index">当前</small
            ><ArrowUpRight v-else :size="15" />
          </button>
        </div>
      </template>
    </div>
  </details>
</template>
<style scoped>
.trace {
  border: 1px solid var(--edge);
  border-radius: 10px;
  margin-top: 18px;
  overflow-wrap: anywhere;
  font-size: 14px;
}
summary,
.choices,
.node,
.impact button,
.join {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
summary {
  cursor: pointer;
  padding: 13px 16px;
  color: var(--green);
}
summary span,
small,
.meta,
.node span,
.join,
.impact span {
  font-size: 13px;
  color: var(--muted, #576782);
}
summary span,
.impact span {
  margin-left: auto;
}
.trace[open] summary svg:last-child {
  transform: rotate(180deg);
}
.panel {
  padding: 0 16px 14px;
  line-height: 1.65;
}
.choices {
  margin: 14px 0;
}
.trace button {
  white-space: normal;
  max-width: 100%;
  text-align: left;
  overflow-wrap: anywhere;
  font-size: 13px;
  padding: 6px 10px;
}
.trace button[aria-pressed="true"] {
  background: var(--tint);
  border-color: var(--green);
  color: var(--green);
}
.trace-path {
  container-type: inline-size;
  border-left: 2px solid var(--edge);
  margin-left: 6px;
  padding-left: 15px;
}
.step {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  justify-items: start;
  align-items: start;
  margin: 12px 0;
}
.step:before {
  content: "";
  position: absolute;
  left: -17px;
  top: 17px;
  width: 17px;
  border-top: 2px solid var(--edge);
}
.expression,
.column {
  display: block;
  margin: 5px 0 0;
  white-space: pre-wrap;
  color: var(--green);
}
.origin {
  width: 100%;
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 2px 16px;
  padding-top: 5px;
}
.origin b {
  font-size: 12px;
  color: var(--muted, #576782);
  margin-right: 4px;
}
.origin strong {
  color: #954600;
}
.join {
  flex-basis: 100%;
  gap: 0 14px;
  border-top: 1px dashed var(--edge);
  padding-top: 6px;
}
.impact {
  border-top: 1px solid var(--edge);
  padding-top: 13px;
  display: grid;
  gap: 5px;
}
.impact button {
  width: 100%;
  justify-content: start;
}
.impact button:disabled {
  opacity: 1;
  border-color: transparent;
  cursor: default;
  background: var(--tint);
}
@container (min-width: 520px) {
  .step {
    grid-template-columns: minmax(0, 172px) minmax(0, 1fr);
    column-gap: 16px;
  }
  .origin {
    grid-column: 2;
  }
  .node {
    width: 100%;
    justify-content: start;
  }
  .node span {
    margin-left: auto;
  }
}
@media (max-width: 580px) {
  .panel,
  summary {
    padding-inline: 10px;
  }
  .impact span {
    margin-left: 0;
  }
  .impact button {
    gap: 4px 8px;
  }
}
</style>
