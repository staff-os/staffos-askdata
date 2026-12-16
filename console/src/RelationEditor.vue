<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { computed, nextTick, ref } from "vue";
import {
  ArrowRight,
  CheckCircle2,
  Database,
  GitBranch,
  Plus,
  Trash2,
  X,
} from "lucide-vue-next";
import type { Source } from "./sources/model";
import { eligible, type InputSide } from "./datasets";
import {
  blankNode,
  emptyPair,
  orderTree,
  removeSet,
  status,
  without,
  type Node,
} from "./relations";
import DatasetInput from "./DatasetInput.vue";
const confirmAction = useConfirmation();
const props = defineProps<{ sources: Source[] }>();
const nodes = defineModel<Node[]>({ required: true });
const emit = defineEmits<{ forget: [ids: string[]] }>();
const active = ref(0);
const input = new Map<number, InstanceType<typeof DatasetInput>>();
const tree = computed(() => orderTree(nodes.value));
const missing = computed(
  () => nodes.value.filter((_, i) => status(nodes.value, i)).length,
);
const name = (i: number) =>
  props.sources.find((s) => s.id === nodes.value[i].side.ref.source)?.name ||
  "选择连接";
const title = (i: number) =>
  i === 0 ? "主表" : i === 1 ? "关联表" : "关联表" + i;
function add() {
  nodes.value.push(blankNode());
  active.value = nodes.value.length - 1;
}
function choose(i: number, side: InputSide) {
  const node = nodes.value[i];
  emit("forget", [node.side.ref.source]);
  node.side = side;
  node.changed = false;
  node.pairs = [emptyPair()];
  nodes.value.forEach((n, j) => {
    if (j && n.parent === i) n.pairs = [emptyPair()];
  });
}
async function remove(index: number) {
  const drop = removeSet(nodes.value, index);
  if (
    !(await confirmAction(
      "移除关联表",
      "将移除 " +
        Array.from(drop)
          .map((i) => name(i))
          .join("、") +
        " 及其分析字段，已保存的连接会保留。",
      "移除关联",
      "danger",
    ))
  )
    return;
  emit(
    "forget",
    Array.from(drop).map((i) => nodes.value[i].side.ref.source),
  );
  active.value = 0;
  nodes.value = without(nodes.value, drop);
}
async function inspect() {
  await nextTick();
  for (let i = 0; i < nodes.value.length; i++) {
    if (!nodes.value[i].side.ref.source) continue;
    try {
      await input.get(i)?.inspect();
    } catch (e) {
      active.value = i;
      throw e;
    }
  }
  const first = nodes.value.findIndex((_, i) => !!status(nodes.value, i));
  active.value = Math.max(first, 0);
}
defineExpose({ inspect });
</script>
<template>
  <div class="graph">
    <div class="tree">
      <div class="dsbar">
        <h3><GitBranch :size="17" />关联路径</h3>
        <small>{{ nodes.length }} / 6 张表</small>
      </div>
      <button
        v-for="{ index: i, depth } in tree"
        :key="i"
        class="branch"
        :aria-label="'配置' + title(i)"
        :aria-pressed="active === i"
        @click="active = i"
        :style="{
          marginLeft: depth * 12 + 'px',
          width: 'calc(100% - ' + depth * 12 + 'px)',
        }"
      >
        <Database :size="16" /><span
          ><small
            >{{ i ? "关联表 " + i : "主表"
            }}{{
              i ? " · " + (nodes[i].strict ? "全部匹配" : "保留缺失") : ""
            }}</small
          >
          <b>{{ name(i) }}</b>
          <small v-if="status(nodes, i)" class="issue">{{
            status(nodes, i)
          }}</small>
          <small v-else-if="i"
            >{{ name(nodes[i].parent) }} →
            {{
              nodes[i].pairs.map((p) => p.left + " = " + p.right).join(" 且 ")
            }}</small
          > </span
        ><CheckCircle2 v-if="!status(nodes, i)" :size="16" />
      </button>
      <button
        class="add"
        :disabled="
          nodes.length >= 6 || nodes.length >= sources.length || !!missing
        "
        @click="add"
      >
        <Plus :size="16" />添加关联表
      </button>
      <p>
        {{
          missing
            ? "还有 " + missing + " 张表需要配置，请点选对应表。"
            : nodes.length >= 6
              ? "已达到 6 张表的上限。"
              : nodes.length >= sources.length
                ? "保存更多连接后可继续关联。"
                : "可以再选一张档案表，也可以直接配置分析字段。"
        }}
      </p>
    </div>
    <template v-for="(n, i) in nodes" :key="i">
      <div v-show="active === i" class="edge">
        <div class="dsbar" v-if="i">
          <h3>{{ name(n.parent) }} <ArrowRight :size="16" /> {{ name(i) }}</h3>
          <button class="link" @click="remove(i)">
            <Trash2 :size="15" />移除关联
          </button>
        </div>
        <p v-if="n.changed" class="warning">
          来源版本已变化，请重新确认租户范围、关联键和分析字段。
        </p>
        <label v-if="i"
          >上游表<select
            :aria-label="title(i) + '上游表'"
            v-model="n.parent"
            @change="n.pairs = [emptyPair()]"
          >
            <option v-for="(_, j) in nodes.slice(0, i)" :key="j" :value="j">
              {{ j ? "关联表 " + j : "主表" }} · {{ name(j) }}
            </option>
          </select></label
        >
        <DatasetInput
          :ref="
            (v) => {
              if (v) input.set(i, v as InstanceType<typeof DatasetInput>);
              else input.delete(i);
            }
          "
          :model-value="n.side"
          @update:model-value="choose(i, $event)"
          :sources="
            sources.filter(
              (s) =>
                !nodes.some(
                  (node, j) => j !== i && node.side.ref.source === s.id,
                ),
            )
          "
          :label="title(i)"
        />
        <template v-if="i">
          <div class="dsbar">
            <h3>匹配条件 <small>多对一 · 所有条件同时成立</small></h3>
            <button
              :disabled="n.pairs.length >= 3"
              @click="n.pairs.push(emptyPair())"
            >
              <Plus :size="14" />添加条件
            </button>
          </div>
          <div class="pair" v-for="(pair, k) in n.pairs" :key="k">
            <label
              >{{ name(n.parent)
              }}<select
                v-model="pair.left"
                :aria-label="
                  (i === 1 ? '主表' : title(i) + '上游') +
                  '关联键' +
                  (k ? k + 1 : '')
                "
              >
                <option value="">上游字段</option>
                <option
                  v-for="c in eligible(nodes[n.parent].side)"
                  :key="c.name"
                  :value="c.name"
                >
                  {{ c.name }}
                </option>
              </select></label
            >
            <b>=</b>
            <label
              >{{ name(i)
              }}<select
                v-model="pair.right"
                :aria-label="title(i) + '关联键' + (k ? k + 1 : '')"
              >
                <option value="">档案字段</option>
                <option
                  v-for="c in eligible(n.side)"
                  :key="c.name"
                  :value="c.name"
                >
                  {{ c.name }}
                </option>
              </select></label
            >
            <button
              v-if="n.pairs.length > 1"
              class="link"
              :aria-label="'移除条件' + (k + 1)"
              @click="n.pairs.splice(k, 1)"
            >
              <X :size="15" />
            </button>
          </div>
          <label class="inline"
            ><input
              type="checkbox"
              v-model="n.strict"
            />有未匹配行时禁止发布</label
          >
          <p>
            {{
              n.strict
                ? "上游有值时必须找到唯一档案。"
                : "保留全部主表行，未匹配的档案维度显示为空。"
            }}档案键重复或为空时会停止发布。
          </p>
        </template>
        <p v-else>
          主表决定统计行数和可用度量。关联表可补充仓库、商品等维度。每张档案表的关联键必须唯一。
        </p>
      </div></template
    >
  </div>
</template>
<style scoped>
.graph {
  display: grid;
  grid-template-columns: minmax(230px, 29%) minmax(0, 1fr);
  gap: 22px;
  align-items: start;
}
.tree {
  background: var(--bg);
  padding: 16px;
  border-radius: 10px;
  border: 1px solid var(--edge);
}
.tree .branch {
  position: relative;
  display: grid;
  grid-template-columns: auto 1fr auto;
  text-align: left;
  padding: 11px;
  align-items: start;
  margin: 8px 0;
}
.branch:not(:first-of-type):before {
  content: "";
  position: absolute;
  top: 8px;
  left: -10px;
  width: 9px;
  height: 14px;
  border-left: 1px solid var(--muted);
  border-bottom: 1px solid var(--muted);
  border-bottom-left-radius: 5px;
}
.branch small,
.branch b {
  display: block;
}
.branch b {
  margin: 2px 0;
}
.branch[aria-pressed="true"] {
  border-color: var(--green);
  background: var(--tint);
  color: var(--green);
}
.branch svg {
  margin-top: 3px;
  color: var(--green);
}
.tree p,
.edge p {
  font-size: 13px;
  margin: 12px 0 0;
}
.tree .add {
  width: 100%;
  margin-top: 12px;
  color: var(--green);
  border-style: dashed;
}
.issue {
  color: #995319;
}
:global(:root[data-theme="dark"]) .issue {
  color: #ffbb80;
}
.edge {
  min-width: 0;
}
.edge .relation {
  margin-bottom: 16px;
}
.pair {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr) auto;
  align-items: end;
  gap: 10px;
  margin-bottom: 16px;
}
.pair label {
  margin: 0;
}
.pair b,
.pair button {
  margin-bottom: 10px;
}
@media (max-width: 900px) {
  .graph {
    grid-template-columns: minmax(0, 1fr);
    gap: 14px;
  }
  .pair {
    gap: 5px;
  }
  .tree {
    padding: 12px;
  }
}
</style>
