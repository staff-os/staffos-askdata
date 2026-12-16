<script setup lang="ts">
import { computed } from "vue";
import { ArrowRight, ArrowRightLeft } from "lucide-vue-next";
import { binding } from "./revisions";
import { operations, type Spec, type Op } from "./datasets";
type Bound = {
  source: string;
  column: string;
  role: string;
  op: Op;
  label: string;
  type?: string;
};
export type Transfer = {
  before: string[];
  after: string[];
  previous: Bound[];
  current: Bound[];
};
const props = defineProps<{
  change: Transfer;
  members: import("./ReaderPicker.vue").Member[];
  prior: Spec;
  current: Spec;
  sourceName: (id: string) => string;
}>();
const confirmed = defineModel<boolean>("confirmed");
const shared = defineModel<boolean>("shared");
const groups = computed(() => [
  { title: "原连接", ids: props.change.before, spec: props.prior },
  { title: "新连接", ids: props.change.after, spec: props.current },
]);
const rows = computed(() => {
  const { previous, current } = props.change;
  return [...new Set([...previous, ...current].map((f) => f.label))].map(
    (label) => {
      const from = previous.find((f) => f.label === label),
        to = current.find((f) => f.label === label);
      return { label, from, to };
    },
  );
});
function role(f: Bound) {
  if (f.role === "number") return "度量 · " + operations[f.op];
  return (
    {
      input: "计算输入",
      day: "按日",
      month: "按月",
      text: "文本维度",
    } as Record<string, string>
  )[f.role];
}
</script>
<template>
  <div class="type-review transfer">
    <h3><ArrowRightLeft :size="16" />核对跨连接迁移</h3>
    <p>
      请核对租户范围、关联条件和每个业务字段。发布后，问数将从新版本读取数据。
    </p>
    <div class="source-list">
      <div v-for="g in groups" :key="g.title">
        <b>{{ g.title }}</b>
        <div v-for="(id, i) in g.ids" :key="id">
          <span>{{ i ? "关联表" : "主表" }} · {{ sourceName(id) }}</span>
          <small
            v-for="(line, j) in binding(g.spec, id, sourceName, true)"
            :key="j"
            >{{ line }}</small
          >
        </div>
      </div>
    </div>
    <div class="transfer-row" v-for="r in rows" :key="r.label">
      <b>{{ r.label }}</b>
      <div v-if="r.from">
        {{ sourceName(r.from.source) }} · <code>{{ r.from.column }}</code
        ><small>{{ r.from.type || "未记录类型" }} · {{ role(r.from) }}</small>
      </div>
      <span v-else>新增</span>
      <ArrowRight :size="15" />
      <div v-if="r.to">
        {{ sourceName(r.to.source) }} · <code>{{ r.to.column }}</code
        ><small>{{ r.to.type || "未知类型" }} · {{ role(r.to) }}</small>
      </div>
      <b class="warning" v-else>原业务名已移除</b>
    </div>
    <label
      ><input
        type="checkbox"
        v-model="confirmed"
      />已核对新旧连接与字段映射</label
    >
    <div class="audience">
      <template v-if="current.readers.length">
        <strong>本次指定 {{ current.readers.length }} 位读者</strong>
        <p>
          {{
            members
              .map((m) =>
                [m.name, m.account, "编号 " + m.id].filter(Boolean).join(" · "),
              )
              .join("、")
          }}
        </p>
        <label
          ><input
            type="checkbox"
            v-model="shared"
          />确认上述读者可以查询新来源的数据</label
        >
      </template>
      <b v-else>本次仅自己可见，原读者不会自动获得新版本权限。</b>
    </div>
  </div>
</template>
<style scoped>
.transfer {
  overflow-wrap: anywhere;
  font-size: 13px;
}
.source-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 12px;
}
.source-list > div {
  background: var(--panel);
  border-radius: 7px;
  padding: 12px 16px;
}
.source-list span,
.transfer small {
  display: block;
  margin-top: 5px;
  line-height: 1.5;
}
.transfer-row {
  display: grid;
  grid-template-columns: minmax(0, 18%) minmax(0, 1fr) 18px minmax(0, 1fr);
  gap: 12px;
  align-items: center;
  border-top: 1px solid var(--edge);
  padding: 10px 0;
}
.audience {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--edge);
}
@media (max-width: 740px) {
  .transfer-row,
  .source-list {
    grid-template-columns: minmax(0, 1fr);
    gap: 6px;
  }
  .transfer-row svg {
    transform: rotate(90deg);
  }
  .transfer label {
    display: grid;
    grid-template-columns: 16px 1fr;
  }
}
</style>
