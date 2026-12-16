<script setup lang="ts">
import { computed, ref } from "vue";
import {
  Star,
  Search,
  Trash2,
  X,
  ArrowRight,
  ShieldAlert,
} from "lucide-vue-next";
import { busy } from "./api";
import { time } from "./sources/model";
import { heading, filterText, rankLabel, fixedConditions } from "./dialogue";
import type { ModelField } from "./datasets";
import {
  findStars,
  changes,
  origin,
  resolved,
  starTitle,
  type Starred,
} from "./questionStars";
const props = defineProps<{
  items: Starred[];
  version: number;
  name: string;
  fields: ModelField[];
}>();
defineEmits<{ run: [item: Starred]; remove: [item: Starred]; close: [] }>();
const search = ref(""),
  checking = ref("");
const results = computed(() =>
  findStars(props.items, search.value, props.fields),
);
</script>
<template>
  <section class="stars" aria-label="个人收藏">
    <header>
      <h2>
        <Star :size="18" />我的收藏 <small>{{ items.length }} / 30</small>
      </h2>
      <label v-if="items.length"
        ><Search :size="16" /><input
          type="search"
          v-model="search"
          @input="checking = ''"
          aria-label="搜索收藏"
          placeholder="搜索口径、术语或条件"
      /></label>
      <button
        class="link"
        aria-label="关闭收藏"
        @click="$emit('close')"
        :disabled="busy"
      >
        <X :size="18" />
      </button>
    </header>
    <p v-if="!items.length">
      在查询结果上点「收藏问题」，就能在这里重新提问。清空历史后仍可使用收藏。
    </p>
    <template v-else>
      <p>
        仅自己可见 · 使用「{{ name }}」v{{ version }}
        和当前权限重新计算。日期沿用收藏时的具体范围。
      </p>
      <p v-if="!results.length" role="status">
        没有匹配的收藏。<button class="link" @click="search = ''">
          清除搜索
        </button>
      </p>
      <div class="list">
        <article v-for="s in results" :key="s.id">
          <div class="star-row">
            <div class="meta">
              <div>
                <span :class="{ warn: s.review || !s.intent }">{{
                  changes(s, version)
                }}</span
                ><small>v{{ s.version }} · {{ time(s.time) }}</small>
              </div>
              <template v-if="s.intent"
                ><b>{{ starTitle(s.intent, fields) }}</b
                ><small class="source" v-if="origin(s.intent.query)">{{
                  origin(s.intent.query)
                }}</small></template
              >
              <small v-else>字段、条件值或授权已变化，请重新提问。</small>
            </div>
            <div class="ops">
              <button
                v-if="s.intent && s.review"
                :aria-expanded="checking === s.id"
                :disabled="busy"
                @click="checking = checking === s.id ? '' : s.id"
              >
                {{ checking === s.id ? "收起核对" : "核对条件" }}
              </button>
              <button
                v-else-if="s.intent"
                :disabled="busy"
                @click="$emit('run', s)"
              >
                重新提问<ArrowRight :size="15" />
              </button>
              <button class="link" :disabled="busy" @click="$emit('remove', s)">
                <Trash2 :size="15" />移除
              </button>
            </div>
          </div>
          <div v-if="s.intent && checking === s.id" class="review">
            <strong><ShieldAlert :size="16" />请核对本次查询</strong>
            <dl>
              <dt>数据范围</dt>
              <dd>
                {{ name }} · v{{ s.version }} → v{{ version }} · 按当前授权取数
              </dd>
              <dt>查询口径</dt>
              <dd>
                {{ heading(resolved(s.intent.query, fields))
                }}{{ s.intent.rank ? " · " + rankLabel(s.intent.rank) : "" }}
              </dd>
              <dt>固定条件</dt>
              <dd>
                {{
                  fixedConditions(s.intent.query)
                    .map((f) => filterText(f))
                    .join("，") || "无"
                }}
              </dd>
              <dt>手动筛选</dt>
              <dd>
                {{
                  s.intent.filters.map((f) => filterText(f)).join("，") || "无"
                }}
              </dd>
            </dl>
            <small
              >数据或授权范围可能已改变。确认后将更新收藏的核对版本，并从新结果开始追问。</small
            >
            <button class="primary" :disabled="busy" @click="$emit('run', s)">
              确认并重算<ArrowRight :size="15" />
            </button>
          </div>
        </article>
      </div>
    </template>
  </section>
</template>
<style scoped>
.stars {
  border: 1px solid var(--edge);
  border-radius: 12px;
  background: var(--panel);
  padding: 18px 22px;
  margin: 16px 0;
}
header,
h2,
.star-row,
.ops,
.meta div,
strong,
label {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.stars header h2 {
  margin: 0 auto 0 0;
  font-size: 17px;
}
small,
p,
label {
  font-weight: 400;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.65;
}
label {
  flex-wrap: nowrap;
  position: relative;
}
label svg {
  position: absolute;
  left: 11px;
}
label input {
  padding-left: 34px;
  min-width: 0;
  width: 248px;
}
p {
  margin: 9px 0;
}
p button.link {
  display: inline-flex;
}
.list {
  max-height: min(54vh, 520px);
  overflow: auto;
  scrollbar-gutter: stable;
}
article {
  border-top: 1px solid var(--edge);
  padding: 15px 6px 15px 0;
}
.meta {
  flex: 1 1 330px;
  min-width: 0;
  display: grid;
  gap: 7px;
}
.meta b {
  font-size: 15px;
  line-height: 1.55;
}
.source {
  color: var(--green);
}
.meta span {
  color: var(--green);
  background: var(--tint);
  border-radius: 5px;
  padding: 3px 7px;
  font-size: 12px;
}
.meta .warn {
  color: #86500a;
  background: #fff1d8;
}
.review {
  margin-top: 14px;
  padding: 14px 18px;
  border-radius: 8px;
  background: var(--bg);
}
.review button {
  margin: 12px 0 0 auto;
}
dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 8px 16px;
  font-size: 14px;
  line-height: 1.65;
}
dt {
  color: var(--muted);
}
dd {
  margin: 0;
}
@media (max-width: 680px) {
  .stars {
    padding: 14px;
  }
  label {
    order: 3;
    width: 100%;
  }
  label input {
    width: 100%;
  }
  .review {
    padding: 12px;
  }
  .ops {
    gap: 6px;
  }
  .list {
    max-height: 62vh;
  }
}
</style>
