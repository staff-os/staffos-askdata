<script setup lang="ts">
import { computed, ref } from "vue";
import {
  Database,
  History,
  CornerDownRight,
  ArrowUpRight,
  Search,
  ChartNoAxesCombined,
} from "lucide-vue-next";
import { busy, type Catalog } from "./api";
import type { Result } from "./result";
const props = defineProps<{
  cat: Catalog;
  steps: { q: string; id: string }[];
  resumed: boolean;
  clarify: string;
  choices: string[];
  result?: Result;
}>();
const mode = defineModel<string>("mode", { required: true }),
  q = defineModel<string>({ required: true });
defineEmits<{ ask: [text: string]; back: [i: number]; leave: [] }>();
const search = ref("");
const metrics = computed(() =>
  Object.entries(props.cat.metrics).filter(([, v]) =>
    v.join(" ").toLowerCase().includes(search.value.trim().toLowerCase()),
  ),
);
const examples = computed(() => {
  const { metrics, regions, channel } = props.cat;
  const axes = props.result?.dimensions;
  if (props.steps.length)
    return [
      axes?.includes("region") &&
        regions.length &&
        "只看" + (regions.includes("华东") ? "华东" : regions[0]),
      axes?.includes("channel") && "只看线上",
      "清除筛选",
    ];
  return [
    metrics.net && "最近完整周净销售额按区域拆分",
    "销售额是多少",
    channel && metrics.refund && "退款按渠道",
    metrics.paid && "实收金额按月",
  ];
});
</script>
<template>
  <section class="qb">
    <div class="title">
      <strong
        ><Database :size="18" /> 销售流水
        <small>{{
          result?.batch || cat.active?.batch || "尚未发布"
        }}</small></strong
      >
      <button v-if="resumed" @click="$emit('leave')">返回看板</button>
      <label class="inline" v-if="cat.model && !steps.length"
        >解析方式<select v-model="mode">
          <option value="auto">规则优先，模型补充</option>
          <option value="model">模型解析</option>
          <option value="rule">仅规则</option>
        </select></label
      >
    </div>
    <div v-if="steps.length" class="trail">
      <History :size="16" />
      <button
        v-for="(item, i) in steps"
        :key="item.id"
        :class="{ active: i === steps.length - 1 }"
        :title="'重新计算第 ' + (i + 1) + ' 步 · ' + item.q"
        :disabled="busy"
        @click="$emit('back', i)"
      >
        {{ item.q }} ›
      </button>
    </div>
    <template v-if="cat.active">
      <form class="ask" @submit.prevent="$emit('ask', q)">
        <CornerDownRight v-if="steps.length" :size="19" /><Search
          v-else
          :size="19"
        />
        <input
          v-model="q"
          aria-label="输入问题"
          :placeholder="
            steps.length
              ? '继续追问，例如只看线上'
              : '输入想了解的指标，例如净销售额按区域拆分'
          "
          maxlength="180"
        />
        <button class="primary" :disabled="busy || !q.trim()" type="submit">
          查询 ↑
        </button>
      </form>
      <div v-if="clarify" role="status" class="choice">
        <p>{{ clarify }}</p>
        <button
          class="link"
          v-for="s in choices"
          :key="s"
          @click="$emit('ask', s)"
        >
          {{ s }}
        </button>
      </div>
      <div v-else class="examples">
        <small>{{ steps.length ? "继续追问" : "试着问" }}</small
        ><template v-for="s in examples" :key="String(s)"
          ><button v-if="s" :disabled="busy" @click="$emit('ask', s)">
            {{ s }}
          </button></template
        >
      </div>
    </template>
    <p v-else>请联系数据管理员发布已对账的销售数据后再提问。</p>
  </section>
  <section class="shelf" v-if="!steps.length && !clarify && cat.active">
    <div class="title">
      <h2>
        可用指标 <small>{{ metrics.length }}</small>
      </h2>
      <input
        v-model="search"
        type="search"
        aria-label="查找指标"
        placeholder="搜索指标名称或定义"
      />
    </div>
    <p>点击指标查询最近完整周，并与前一周对比。</p>
    <button
      v-for="[key, v] in metrics"
      :key="key"
      @click="$emit('ask', v[0])"
      :disabled="busy"
    >
      <ChartNoAxesCombined :size="19" /><b>{{ v[0] }}</b
      ><span>{{ v[1] }}</span
      ><ArrowUpRight :size="17" />
    </button>
    <p v-if="!metrics.length">
      {{ search ? "没有匹配项，请更换关键词。" : "暂无可查询的指标。" }}
    </p>
  </section>
</template>
<style scoped>
.qb strong svg,
.ask svg,
.shelf svg {
  color: var(--green);
}
.qb label {
  color: var(--muted);
  font-size: 13px;
}
.qb select {
  width: auto;
  margin: 0;
  padding: 6px;
}
.ask {
  margin: 16px 0 12px;
  padding: 10px 12px 10px 18px;
  border: 1px solid color-mix(in srgb, var(--green) 45%, var(--panel));
  gap: 6px;
}
.ask:focus-within {
  border-color: var(--green);
  box-shadow: 0 0 0 3px var(--tint);
}
.ask input:focus {
  outline: 0;
}
.ask button {
  padding-inline: 20px;
}
.examples,
.trail {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--muted);
}
.trail {
  margin-top: 12px;
  max-height: 104px;
  overflow: auto;
}
.trail button,
.examples button {
  padding: 5px 9px;
  border-radius: 6px;
  overflow-wrap: anywhere;
}
.trail button {
  border: 0;
}
.choice {
  padding: 12px;
  background: var(--bg);
  border-radius: 8px;
}
.choice button {
  margin: 4px;
  text-align: left;
  overflow-wrap: anywhere;
}
.shelf input {
  max-width: 255px;
  margin: 0;
  padding: 8px 12px;
}
.shelf h2 {
  margin: 0;
}
.shelf button {
  width: 100%;
  border: 0;
  border-radius: 0;
  border-top: 1px solid var(--edge);
  display: grid;
  align-items: center;
  gap: 12px;
  text-align: left;
  padding: 18px 10px;
  grid-template-columns: 22px minmax(130px, 24%) 1fr 20px;
  overflow-wrap: anywhere;
}
.shelf span {
  color: var(--muted);
}
@container (max-width:560px) {
  .title {
    gap: 8px;
  }
  .shelf button {
    grid-template-columns: 20px 1fr 20px;
    gap: 7px;
    padding: 12px 0;
  }
  .shelf span {
    grid-column: 2;
    grid-row: 2;
    font-size: 13px;
  }
  .ask {
    padding: 7px;
  }
  .ask button {
    padding-inline: 10px;
  }
  .ask svg {
    display: none;
  }
}
section {
  container-type: inline-size;
}
</style>
