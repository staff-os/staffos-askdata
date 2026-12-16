<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from "vue";
import {
  ArrowLeft,
  Activity,
  ChevronLeft,
  ChevronRight,
  Search,
  RefreshCw,
  CheckCircle2,
  AlertCircle,
  PauseCircle,
  Clock3,
  ShieldCheck,
} from "lucide-vue-next";
import { run, busy } from "../api";
import { type Source, type Directory, time, typeName } from "./model";
import {
  diagnosticRows,
  diagnose,
  type Diagnostic,
  maxBatch,
  filters,
  reasons,
} from "./diagnosis";
import SourceIcon from "./SourceIcon.vue";

const props = defineProps<{ dir: Directory }>();
const emit = defineEmits<{ leave: [s?: Source]; checked: [r: Diagnostic] }>();
const rows = computed(() => diagnosticRows(props.dir));
const q = ref(""),
  filter = ref<(typeof filters)[number]>("全部"),
  page = ref(1),
  chosen = ref<string[]>([]);
const matched = computed(() =>
  rows.value.filter(
    (r) =>
      r.text.includes(q.value.trim().toLowerCase()) &&
      (filter.value === "全部" || r.status === filter.value),
  ),
);
const pages = computed(() => Math.max(1, Math.ceil(matched.value.length / 8)));
const visible = computed(() =>
  matched.value.slice((page.value - 1) * 8, page.value * 8),
);
const remaining = computed(() =>
  matched.value.filter((r) => !r.s.paused && !chosen.value.includes(r.s.id)),
);
const selected = computed(() =>
  rows.value
    .filter((r) => chosen.value.includes(r.s.id) && !r.s.paused)
    .map((r) => r.s),
);
watch([filter, q], () => (page.value = 1));
watch(pages, (n) => (page.value = Math.min(page.value, n)));
const active = ref<Source>(),
  stop = ref(false),
  total = ref(0),
  complete = ref(0),
  failed = ref<Source[]>([]);
onBeforeUnmount(() => (stop.value = true));
function start(items: Source[]) {
  if (!items.length || items.length > maxBatch) return;
  run(async () => {
    stop.value = false;
    failed.value = [];
    total.value = items.length;
    complete.value = 0;
    chosen.value = items.map((s) => s.id);
    try {
      for (const s of items) {
        if (stop.value) break;
        active.value = s;
        const result = await diagnose(s);
        emit("checked", result);
        complete.value++;
        chosen.value = chosen.value.filter((id) => id !== s.id);
        if (result.code !== "OK") failed.value.push(s);
      }
    } finally {
      active.value = undefined;
    }
  });
}
</script>
<template>
  <div class="diagnosis">
    <button class="dc-link" :disabled="busy" @click="emit('leave')">
      <ArrowLeft :size="16" />返回连接列表
    </button>
    <div class="dc-heading">
      <div>
        <h1>批量诊断</h1>
        <div class="dc-note">
          检查数据库账号能否读取表结构，保留上次检查时间和结果。
        </div>
      </div>
      <div class="dc-actions">
        <button
          v-if="failed.length && !active"
          :disabled="busy"
          @click="start(failed)"
        >
          <RefreshCw :size="15" />重试失败项（{{ failed.length }}）
        </button>
        <button v-if="active" :disabled="stop" @click="stop = true">
          {{ stop ? "正在停止" : "当前项结束后停止" }}
        </button>
        <button
          v-else
          class="primary"
          :disabled="busy || !selected.length"
          @click="start(selected)"
        >
          <Activity :size="16" />开始诊断（{{ selected.length }}）
        </button>
      </div>
    </div>
    <div v-if="total" role="status" class="summary">
      <div class="dc-tools">
        <b>{{
          active
            ? "正在检查 · " + active.name
            : complete === total
              ? "本轮诊断完成"
              : "本轮诊断已中止"
        }}</b>
        <div class="dc-actions">
          <span>{{ complete }} / {{ total }} 已检查</span
          ><span class="good">正常 {{ complete - failed.length }}</span
          ><span :class="{ bad: failed.length }">异常 {{ failed.length }}</span
          ><span v-if="!active && complete < total"
            >未检查 {{ total - complete }}</span
          >
        </div>
      </div>
      <progress :value="complete" :max="total" aria-label="诊断进度"></progress>
    </div>
    <section class="dc-card">
      <div class="dc-tools">
        <div class="tabs">
          <button
            v-for="f in filters"
            :key="f"
            :aria-pressed="filter === f"
            :disabled="busy"
            @click="filter = f"
          >
            {{ f }}
            <span>{{
              f === "全部"
                ? rows.length
                : rows.filter((r) => r.status === f).length
            }}</span>
          </button>
        </div>
        <div class="dc-search">
          <Search :size="16" /><input
            v-model="q"
            :disabled="busy"
            type="search"
            aria-label="筛选诊断连接"
            placeholder="搜索连接、地址或表名"
          />
        </div>
      </div>
      <div class="bar">
        <span>已选 {{ selected.length }} / {{ maxBatch }}</span>
        <button
          class="dc-link"
          :disabled="
            busy ||
            !remaining.length ||
            remaining.length + selected.length > maxBatch
          "
          @click="chosen.push(...remaining.map((r) => r.s.id))"
        >
          选择匹配项
        </button>
        <button
          class="dc-link"
          :disabled="busy || !selected.length"
          @click="chosen = []"
        >
          清除选择
        </button>
        <span v-if="remaining.length + selected.length > maxBatch"
          >每次最多检查 {{ maxBatch }} 个，请筛选或逐条选择。</span
        >
      </div>
      <div
        v-for="{ s, kind, last, status, object } in visible"
        :key="s.id"
        class="record"
        :class="{ picked: chosen.includes(s.id) }"
      >
        <label class="dc-line">
          <input
            type="checkbox"
            v-model="chosen"
            :value="s.id"
            :aria-label="'诊断 ' + s.name"
            :disabled="
              busy ||
              s.paused ||
              (!chosen.includes(s.id) && selected.length >= maxBatch)
            "
          />
          <SourceIcon :kind="kind" /><span
            ><b>{{ s.name }}</b
            ><small
              >{{ typeName(kind) }} · {{ object }} · v{{ s.revision }}</small
            ></span
          ></label
        >
        <div v-if="active?.id === s.id" class="dc-line">
          <Activity :size="16" />正在检查
        </div>
        <div v-else>
          <div
            class="dc-line verdict"
            :class="{ good: status === '正常', bad: status === '异常' }"
          >
            <component
              :is="
                s.paused
                  ? PauseCircle
                  : !last
                    ? Clock3
                    : last.code === 'OK'
                      ? CheckCircle2
                      : AlertCircle
              "
              :size="16"
            />
            {{ last ? reasons[last.code][0] : status }}
          </div>
          <small v-if="last"
            >{{ time(last.checkedAt) }} · {{ last.elapsedMs }} ms</small
          >
        </div>
        <div class="note">
          {{
            s.paused
              ? "恢复连接后可检查"
              : !last
                ? "尚无本版本的诊断记录"
                : last.code === "OK"
                  ? last.columns + " 个字段可读"
                  : reasons[last.code][1]
          }}
        </div>
        <div class="dc-actions">
          <button
            v-if="!s.paused"
            class="dc-link"
            :disabled="busy"
            :aria-label="'单独检查 ' + s.name"
            @click="start([s])"
          >
            {{ last ? "重测" : "检查" }}
          </button>
          <button
            class="dc-link"
            :disabled="busy"
            :aria-label="'查看连接 ' + s.name"
            @click="emit('leave', s)"
          >
            详情
          </button>
        </div>
      </div>
      <div class="dc-empty" v-if="!visible.length">
        没有符合条件的数据库连接<button
          @click="
            filter = '全部';
            q = '';
          "
          :disabled="busy"
        >
          清空筛选
        </button>
      </div>
      <div v-if="pages > 1" class="dc-pagination">
        <span>共 {{ matched.length }} 个连接</span>
        <div class="dc-actions">
          <button
            :disabled="busy || page === 1"
            aria-label="上一页诊断"
            @click="page--"
          >
            <ChevronLeft :size="16" /></button
          >{{ page }} / {{ pages
          }}<button
            :disabled="busy || page === pages"
            aria-label="下一页诊断"
            @click="page++"
          >
            <ChevronRight :size="16" />
          </button>
        </div>
      </div>
    </section>
    <div class="dc-note">
      <ShieldCheck
        :size="16"
      />只读检查不获取业务行，不影响已发布数据与复核排期。本地
      文件需在接入时单独检查。
    </div>
  </div>
</template>
<style scoped>
.diagnosis .dc-heading .dc-note {
  margin: 6px 0 0;
}
.summary {
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 10px;
  margin-bottom: 16px;
  overflow: hidden;
  font-size: 13px;
}
.summary b {
  overflow-wrap: anywhere;
}
progress {
  display: block;
  width: 100%;
  height: 4px;
  border: none;
  accent-color: var(--green);
}
progress::-webkit-progress-bar {
  background: var(--tint);
}
progress::-webkit-progress-value {
  background: var(--green);
}
.tabs,
.bar {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.tabs button {
  padding: 5px 10px;
  border: 0;
  font-size: 14px;
  background: transparent;
  color: var(--muted);
  gap: 6px;
}
.tabs button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
.tabs span {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.bar {
  gap: 15px;
  background: var(--bg);
  padding: 9px 20px;
  font-size: 13px;
  color: var(--muted);
}
.record {
  display: grid;
  align-items: center;
  gap: 18px;
  grid-template-columns:
    minmax(180px, 1.2fr) minmax(170px, 0.8fr) minmax(150px, 1fr)
    auto;
  padding: 18px 20px;
  border-top: 1px solid var(--edge);
  overflow-wrap: anywhere;
}
.record.picked {
  background: var(--tint);
}
.record input {
  flex: none;
  width: 16px;
  height: 16px;
  accent-color: var(--green);
}
.record label {
  font-weight: 400;
  cursor: pointer;
}
.verdict {
  font-weight: 500;
  gap: 7px;
}
.note,
small {
  color: var(--muted);
  font-size: 13px;
}
.good {
  color: var(--success);
}
.bad {
  color: var(--failure);
}
@media (max-width: 980px) {
  .record {
    grid-template-columns: minmax(0, 1fr) auto;
    padding: 16px;
    gap: 10px;
  }
  .record label,
  .record .note {
    grid-column: 1/-1;
  }
  .record .dc-actions {
    grid-area: 2/2;
  }
  .tabs button {
    padding: 4px 6px;
  }
  .bar {
    padding: 10px 14px;
  }
  .dc-search {
    width: 100%;
  }
}
</style>
