<script setup lang="ts">
import { computed, ref } from "vue";
import {
  ArrowRight,
  ScanSearch,
  ShieldCheck,
  TriangleAlert,
  Search,
  ChevronRight,
} from "lucide-vue-next";
import type { Launch } from "../datasets";
import { busy, run } from "../api";
import { time, type Column, type Source, type Directory } from "./model";
import { impactFor } from "./impact";
const props = defineProps<{
  dir: Directory;
  source: Source;
  current?: Column[];
  inspect?: () => Promise<void>;
}>();
defineEmits<{ dataset: [v: Launch] }>();
const query = ref(""),
  id = ref("");
const affected = computed(() =>
  (props.dir.datasets ?? [])
    .flatMap((h) => impactFor(h, props.source, props.dir, props.current) ?? [])
    .sort(
      (a, b) =>
        b.issues - a.issues ||
        Number(b.changed) - Number(a.changed) ||
        b.head.time.localeCompare(a.head.time),
    ),
);
const matches = computed(() =>
  affected.value.filter((item) =>
    item.search.includes(query.value.trim().toLowerCase()),
  ),
);
const item = computed(
  () => matches.value.find((x) => x.head.id === id.value) ?? matches.value[0],
);
const restricted = computed(
  () => props.dir.usage?.[props.source.id]?.restricted,
);
</script>
<template>
  <div class="impact">
    <div class="dc-tools">
      <div>
        <h2>
          关联数据集 <span>{{ affected.length }}</span>
        </h2>
        <small
          >仅列出你可维护的已发布数据集。更新连接不会改写已发布快照。</small
        >
      </div>
      <button
        v-if="inspect && affected.length"
        :disabled="busy"
        @click="run(inspect)"
      >
        <ScanSearch :size="16" />核对源列
      </button>
    </div>
    <p v-if="restricted" class="privacy">
      <ShieldCheck
        :size="16"
      />还有你无权维护的数据集引用此连接。请联系相关维护人解除引用后再删除。
    </p>
    <div class="pathway" v-if="affected.length">
      <aside>
        <label
          ><Search :size="15" /><input
            v-model="query"
            type="search"
            aria-label="搜索下游数据集或字段"
            placeholder="查找数据集或字段"
        /></label>
        <div class="choices">
          <button
            v-for="row in matches"
            :key="row.head.id"
            :aria-pressed="item?.head.id === row.head.id"
            @click="id = row.head.id"
          >
            <span
              ><b>{{ row.head.spec.name }}</b
              ><small
                >{{ row.role }} · {{ row.rows.length }} 个源列 ·
                <span
                  :class="{ caution: row.issues || row.changed || row.paused }"
                  >{{ row.status }}</span
                ></small
              ></span
            ><ChevronRight :size="15" />
          </button>
        </div>
        <button v-if="!matches.length" class="dc-link" @click="query = ''">
          清空筛选
        </button>
      </aside>
      <div v-if="item" class="mapping">
        <div class="dc-tools">
          <div>
            <h2>
              {{ item.head.spec.name }} <span>v{{ item.head.version }}</span>
            </h2>
            <small>{{ time(item.head.time) }} 发布</small>
          </div>
          <button
            v-if="!item.paused"
            class="dc-link"
            :disabled="busy"
            @click="
              $emit('dataset', {
                id: source.id,
                revision: source.revision,
                update: { id: item.head.id, version: item.head.version },
              })
            "
          >
            更新数据集 <ArrowRight :size="14" />
          </button>
        </div>
        <div class="trail">
          <b>{{ source.name }}</b> <span>v{{ item.revision }}</span
          ><ArrowRight :size="15" /> {{ item.role }} ·
          {{ item.rows.length }} 个源列
        </div>
        <p v-if="item.changed" class="caution">
          当前连接为 v{{
            source.revision
          }}，更新时请重新指定租户范围、关联键和字段。
        </p>
        <p v-if="item.paused" class="caution">
          有连接已暂停或不可用，请恢复连接后再更新数据集。
        </p>
        <p v-else-if="item.issues" class="alert">
          <TriangleAlert :size="16" />{{ item.issues }} 个源列异常。{{
            item.issues > item.drift ? "请恢复或重新选择缺失、重名的列。" : ""
          }}{{ item.drift ? "更新数据集时需确认类型变化。" : "" }}
        </p>
        <p v-else-if="current && item.unknown" class="caution">
          所需列名均存在，历史版本未记录全部类型。重新发布后可核对类型。
        </p>
        <p v-else-if="current" class="ok">
          所需列名和发布类型均一致。关联结果和金额仍需核对。
        </p>
        <p v-else>
          {{
            source.ref === "csv"
              ? "更新时需重新上传 CSV 或 Excel 文件。"
              : "按发布时的定义列出字段，尚未核对当前表结构。"
          }}
        </p>
        <table>
          <thead>
            <tr>
              <th>源列</th>
              <th>用途</th>
              <th>业务字段 / 关联目标</th>
            </tr>
          </thead>
          <tbody
            v-for="r in item.rows"
            :key="r.column"
            :class="{ missing: r.issue }"
          >
            <tr v-for="(use, i) in r.uses" :key="i">
              <th v-if="!i" scope="rowgroup" :rowspan="r.uses.length">
                <code>{{ r.column }}</code>
                <small v-if="r.before" class="sql-kind"
                  >发布 {{ r.before }}</small
                >
                <small
                  v-if="r.actual && (!r.before || r.actual !== r.before)"
                  class="sql-kind"
                  >当前 {{ r.actual }}</small
                >
                <small v-if="r.issue" class="alert">{{ r.issue }}</small>
              </th>
              <td>{{ use.role }}</td>
              <td>{{ use.target }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-else class="dc-empty">没有匹配的数据集或字段</div>
    </div>
    <div v-else-if="!restricted" class="dc-empty">
      当前没有已发布的通用数据集引用此连接
    </div>
  </div>
</template>
<style scoped>
.impact {
  padding: 20px 22px 24px;
  overflow-wrap: anywhere;
}
.impact .dc-tools {
  padding: 0;
  gap: 12px;
}
.impact h2 {
  flex-wrap: wrap;
  gap: 8px;
}
.impact h2 span {
  font-size: 12px;
  background: var(--tint);
  color: var(--green);
  border-radius: 5px;
  padding: 2px 7px;
  font-weight: 500;
}
.pathway {
  margin-top: 18px;
  display: grid;
  grid-template-columns: minmax(215px, 27%) minmax(0, 1fr);
  border: 1px solid var(--edge);
  border-radius: 9px;
  overflow: hidden;
}
.pathway aside {
  padding: 12px;
  border-right: 1px solid var(--edge);
  min-width: 0;
}
.pathway label {
  position: relative;
  display: flex;
  align-items: center;
}
.pathway label svg {
  position: absolute;
  left: 10px;
  color: var(--muted);
}
.impact .pathway label input[type="search"] {
  margin-top: 0;
  width: 100%;
  padding-left: 32px;
  min-width: 0;
  font-size: 13px;
}
.choices {
  margin-top: 10px;
  max-height: 440px;
  overflow: auto;
}
.choices button {
  width: 100%;
  display: flex;
  justify-content: space-between;
  text-align: left;
  padding: 11px 10px;
  white-space: normal;
  border: 1px solid transparent;
  gap: 6px;
}
.choices button span,
.dc-tools > div {
  min-width: 0;
}
.choices button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
}
.mapping {
  padding: 20px;
  min-width: 0;
}
.trail,
.privacy,
.alert {
  display: flex;
  align-items: center;
  gap: 7px;
}
.trail {
  margin-top: 18px;
  flex-wrap: wrap;
  border-top: 1px solid var(--edge);
  padding-top: 14px;
}
.trail span,
.impact p {
  font-size: 13px;
  color: var(--muted);
}
.impact .privacy {
  background: var(--bg);
  padding: 10px 12px;
  border-radius: 6px;
}
.impact .caution {
  color: var(--warning);
}
.impact .alert {
  color: var(--failure);
}
.impact .ok {
  color: var(--success);
}
.impact p {
  margin: 8px 0 12px;
}
.impact table {
  table-layout: fixed;
  width: 100%;
  border-collapse: collapse;
  text-align: left;
  font-size: 13px;
}
.impact th,
.impact td {
  padding: 10px;
  border-bottom: 1px solid var(--edge);
  font-weight: 400;
  text-align: left;
}
.impact thead {
  background: var(--bg);
  color: var(--muted);
}
.impact th,
.impact td {
  white-space: normal;
  overflow-wrap: anywhere;
}
.impact tbody th {
  background: transparent;
}
.impact th:first-child {
  width: 32%;
}
.impact thead th:nth-child(2) {
  width: 23%;
}
.impact .sql-kind {
  font-variant-numeric: tabular-nums;
  color: var(--muted);
  white-space: normal;
}
.impact .missing {
  background: var(--failure-bg);
}
@media (max-width: 930px) {
  .impact {
    padding: 15px 12px;
  }
  .pathway {
    grid-template-columns: minmax(0, 1fr);
  }
  .pathway aside {
    border: 0;
    border-bottom: 1px solid var(--edge);
  }
  .choices {
    max-height: 175px;
  }
  .mapping {
    padding: 14px 10px;
  }
  .impact th,
  .impact td {
    padding: 9px 5px;
  }
}
</style>
