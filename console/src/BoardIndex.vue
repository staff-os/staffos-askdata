<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ChevronLeft,
  ChevronRight,
  Search,
  PanelsTopLeft,
  RefreshCw,
  ArrowUpRight,
} from "lucide-vue-next";
import { busy } from "./api";
import { label, representatives, type Board } from "./boards";
const props = defineProps<{
  boards: Board[];
  current?: Board;
  review: boolean;
}>();
defineEmits<{ choose: [board: Board]; refresh: []; start: [] }>();
const search = ref(""),
  scope = ref("all"),
  page = ref(1);
const entries = computed(() =>
  representatives(props.boards, scope.value, search.value),
);
const pages = computed(() => Math.max(1, Math.ceil(entries.value.length / 8)));
const visible = computed(() =>
  entries.value.slice((page.value - 1) * 8, page.value * 8),
);
const pending = computed(
  () => representatives(props.boards, "review", "").length,
);
watch([search, scope], () => {
  page.value = 1;
});
watch(pages, (n) => {
  page.value = Math.min(page.value, n);
});
function reset() {
  search.value = "";
  scope.value = "all";
  page.value = 1;
}
defineExpose({ reset });
</script>
<template>
  <aside class="bd-index">
    <div class="title">
      <h2>
        看板目录 <small>{{ entries.length }}</small>
      </h2>
      <button
        class="icon"
        title="刷新看板"
        aria-label="刷新看板"
        :disabled="busy"
        @click="$emit('refresh')"
      >
        <RefreshCw :size="16" />
      </button>
    </div>
    <label class="find"
      ><Search :size="16" /><input
        type="search"
        aria-label="搜索看板"
        placeholder="搜索名称或历史标题"
        v-model="search"
    /></label>
    <select aria-label="看板范围" v-model="scope">
      <option value="all">全部可见</option>
      <option value="mine">我创建的</option>
      <option value="shared">已共享</option>
      <option v-if="review" value="review">待我复核 ({{ pending }})</option>
    </select>
    <div class="bd-list">
      <button
        v-for="b in visible"
        :key="b.id"
        :disabled="busy"
        :aria-label="label(b)"
        :title="label(b)"
        :class="{ active: b.series === current?.series }"
        @click="$emit('choose', b)"
      >
        <PanelsTopLeft :size="17" /><b>{{ b.title }}</b>
        <small>{{ b.state }} · v{{ b.revision }} · {{ b.size }} 个组件</small>
      </button>
    </div>
    <div v-if="!entries.length" class="empty">
      <p>{{ boards.length ? "没有符合条件的看板" : "还没有可见的看板" }}</p>
      <button v-if="boards.length" @click="reset">重置筛选</button>
    </div>
    <div v-if="pages > 1" class="title pager">
      <button aria-label="上一页看板" :disabled="page === 1" @click="page--">
        <ChevronLeft :size="15" />
      </button>
      <small>{{ page }} / {{ pages }}</small>
      <button
        aria-label="下一页看板"
        :disabled="page === pages"
        @click="page++"
      >
        <ChevronRight :size="15" />
      </button>
    </div>
    <button class="create" @click="$emit('start')" :disabled="busy">
      从问数创建 <ArrowUpRight :size="15" />
    </button>
  </aside>
</template>
<style scoped>
.bd-index {
  padding: 16px;
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 12px;
  min-width: 0;
  align-self: start;
}
h2 {
  margin: 0;
  font-size: 16px;
}
.icon,
.create,
.pager button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 6px;
  color: var(--green);
}
.icon {
  border: 0;
}
.find {
  position: relative;
  display: flex;
  align-items: center;
  margin: 14px 0 9px;
}
.find svg {
  position: absolute;
  left: 10px;
  color: var(--muted);
}
.find input,
select {
  padding: 8px 10px;
  margin: 0;
  font-size: 13px;
}
.find input[type="search"] {
  padding-left: 32px;
}
.bd-list {
  margin: 14px -5px;
  border-top: 1px solid var(--edge);
  padding-top: 8px;
}
.bd-list button {
  display: grid;
  grid-template-columns: 18px minmax(0, 1fr);
  text-align: left;
  gap: 5px 8px;
  align-items: center;
  padding: 11px 9px;
  width: 100%;
  border: none;
}
.bd-list b {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-weight: 550;
}
.bd-list small {
  grid-column: 2;
  font-size: 12px;
}
.bd-list svg {
  color: var(--muted);
}
.bd-list .active svg {
  color: var(--green);
}
.empty {
  text-align: center;
  padding: 16px 0;
}
.create {
  width: 100%;
  padding: 9px;
  margin-top: 10px;
}
@media (max-width: 980px) {
  .bd-list {
    max-height: 210px;
    overflow: auto;
  }
}
</style>
