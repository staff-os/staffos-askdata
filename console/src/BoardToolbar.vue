<script setup lang="ts">
import { computed } from "vue";
import {
  ChevronRight,
  Undo2,
  Redo2,
  RotateCcw,
  MessagesSquare,
} from "lucide-vue-next";
import type { Board } from "./boards";
import { allowed, busy, type Catalog } from "./api";
import type { Result } from "./result";
const props = defineProps<{
  current: Board;
  boards: Board[];
  result?: Result;
  cat: Catalog;
  region: string;
  channel: string;
  editing: boolean;
  channelFirst: boolean;
  undo: boolean;
  redo: boolean;
}>();
const emit = defineEmits<{
  filter: [region: string, channel: string];
  choose: [board: Board];
  edit: [];
  review: [approve: boolean];
  withdraw: [];
  resume: [linked: boolean];
  move: [by: 1 | -1];
}>();
const versions = computed(() =>
  props.boards
    .filter((b) => b.series === props.current.series)
    .sort((a, b) => b.revision - a.revision),
);
const supports = (key: string) =>
  !!props.result &&
  (props.result.widgets || [props.result]).every((v) =>
    v.dimensions?.includes(key),
  );
const first = computed(() =>
  props.channelFirst ? props.channel : props.region,
);
const second = computed(() =>
  props.channelFirst ? props.region : props.channel,
);
function pick(event: Event) {
  const version = versions.value.find(
    (b) => b.id === (event.target as HTMLSelectElement).value,
  );
  if (version) emit("choose", version);
}
</script>
<template>
  <section class="bd-top">
    <div class="title">
      <div class="identity">
        <h2>{{ current.title }}</h2>
        <small
          >{{ current.state }} · {{ current.size }} 个组件
          <template v-if="result"
            >· {{ result.batch }} · {{ result.middle }} 至
            {{ result.end }}（不含）</template
          ></small
        >
      </div>
      <div class="actions">
        <select
          :value="current.id"
          aria-label="查看看板版本"
          :disabled="busy || editing"
          @change="pick"
        >
          <option v-for="v in versions" :key="v.id" :value="v.id">
            v{{ v.revision }} · {{ v.state }}
          </option>
        </select>
        <template
          v-if="current.owned && allowed(cat, 'board:edit') && !editing"
        >
          <button
            v-if="current.latest && result && !region && !channel"
            :disabled="busy"
            @click="emit('edit')"
          >
            编辑新版本
          </button>
          <button
            v-if="current.shared || current.state === '待复核'"
            :disabled="busy"
            @click="emit('withdraw')"
          >
            撤回共享
          </button>
        </template>
        <template v-if="current.reviewable">
          <button
            class="primary"
            :disabled="busy || !result"
            @click="emit('review', true)"
          >
            批准共享
          </button>
          <button :disabled="busy" @click="emit('review', false)">
            退回申请
          </button>
        </template>
      </div>
    </div>
    <div class="actions filters" v-if="!editing">
      <label v-if="supports('region')" class="inline"
        >区域
        <select
          :disabled="busy"
          :value="region"
          aria-label="看板区域"
          @change="
            emit('filter', ($event.target as HTMLSelectElement).value, channel)
          "
        >
          <option value="">全部授权区域</option>
          <option v-for="name in cat.regions" :key="name">{{ name }}</option>
        </select></label
      >
      <label v-if="supports('channel')" class="inline"
        >渠道
        <select
          :disabled="busy"
          :value="channel"
          aria-label="看板渠道"
          @change="
            emit('filter', region, ($event.target as HTMLSelectElement).value)
          "
        >
          <option value="">全部渠道</option>
          <option>线上</option>
          <option>线下</option>
        </select></label
      >
      <div class="actions playback" v-if="undo || redo">
        <button
          aria-label="撤销联动"
          title="撤销联动"
          :disabled="busy || !undo"
          @click="emit('move', -1)"
        >
          <Undo2 :size="15" />
        </button>
        <button
          aria-label="重做联动"
          title="重做联动"
          :disabled="busy || !redo"
          @click="emit('move', 1)"
        >
          <Redo2 :size="15" />
        </button>
      </div>
      <button class="link" :disabled="busy" @click="emit('filter', '', '')">
        <RotateCcw :size="14" />清除联动
      </button>
      <button
        v-if="current.size === 1 && result && (region || channel)"
        :disabled="busy"
        @click="emit('resume', true)"
      >
        <MessagesSquare :size="15" />按当前筛选追问
      </button>
      <button
        class="original"
        v-if="current.size === 1"
        :disabled="busy"
        @click="emit('resume', false)"
      >
        <Undo2 :size="14" />返回原问题
      </button>
    </div>
    <div v-if="region || channel" class="crumb" aria-label="联动路径">
      <button @click="emit('filter', '', '')" :disabled="busy">全部数据</button>
      <ChevronRight :size="14" />
      <button
        v-if="second"
        :disabled="busy"
        :aria-label="channelFirst ? '返回渠道汇总' : '返回区域汇总'"
        @click="
          emit(
            'filter',
            channelFirst ? '' : region,
            channelFirst ? channel : '',
          )
        "
      >
        {{ first }}
      </button>
      <b v-else>{{ first }}</b>
      <template v-if="second"
        ><ChevronRight :size="14" /><b>{{ second }}</b></template
      >
      <span v-if="result">已联动 {{ current.size }} 个组件</span>
    </div>
    <p v-if="!busy && !result">
      本次没有显示数据。请{{
        undo ? "撤销本次操作、" : ""
      }}清除联动或切换到其他可用版本。
    </p>
  </section>
</template>
<style scoped>
.bd-top {
  margin: 0 0 16px;
  overflow: visible;
  padding: 18px 20px;
}
h2 {
  font-size: 20px;
  margin: 0 0 4px;
  overflow-wrap: anywhere;
}
.identity {
  min-width: 0;
}
.actions,
.crumb,
button {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
}
.actions,
.crumb {
  font-size: 13px;
  gap: 10px;
}
.actions select,
.actions button {
  margin: 0;
  width: auto;
  padding: 7px 10px;
}
.filters {
  margin-top: 16px;
  border-top: 1px solid var(--edge);
  padding-top: 14px;
}
.crumb span {
  margin-left: 6px;
  border-left: 1px solid var(--edge);
  padding-left: 12px;
}
.filters .playback {
  gap: 4px;
}
.playback button {
  min-height: 34px;
  min-width: 34px;
  justify-content: center;
  padding: 7px;
}
.filters .original {
  margin-left: auto;
}
.crumb {
  gap: 5px;
  margin-top: 10px;
  color: var(--muted);
}
.crumb button {
  border: 0;
  padding: 3px 4px;
  color: var(--green);
}
.crumb b {
  color: var(--ink);
}
@media (max-width: 680px) {
  .filters .original {
    margin-left: 0;
  }
  .bd-top {
    padding: 14px;
  }
  .filters {
    gap: 6px;
  }
}
</style>
