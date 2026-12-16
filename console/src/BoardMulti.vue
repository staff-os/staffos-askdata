<script setup lang="ts">
import { computed, ref, onMounted, onBeforeUnmount, watch } from "vue";
import {
  Check,
  ChevronLeft,
  ChevronRight,
  ListChecks,
  Search,
  X,
} from "lucide-vue-next";
import { sameValues, options } from "./canvas";
import { type Filter, valuesOf } from "./dialogue";

const props = defineProps<{
  field: string;
  current?: Filter;
  values: string[];
  reset: string[];
}>();
const emit = defineEmits<{ close: []; apply: [values: string[]] }>();
const dialog = ref<HTMLDialogElement>();
const query = ref("");
const page = ref(0);
const size = 10;
const chosen = ref(valuesOf(props.current));
const matched = computed(() => options(props.values, query.value));
const pages = computed(() => Math.ceil(matched.value.length / size));
const shown = computed(() =>
  matched.value.slice(page.value * size, (page.value + 1) * size),
);
const combined = computed(() => [
  ...new Set([...chosen.value, ...shown.value]),
]);
const dormant = computed(() =>
  chosen.value.filter((v) => !props.values.includes(v)),
);
const invalid = computed(
  () => chosen.value.length > 0 && dormant.value.length === chosen.value.length,
);
const changed = computed(() => !sameValues(props.current, chosen.value));
function toggle(value: string) {
  const index = chosen.value.indexOf(value);
  if (index >= 0) chosen.value.splice(index, 1);
  else if (chosen.value.length < 20 && props.values.includes(value))
    chosen.value.push(value);
}
watch(query, () => (page.value = 0));
onMounted(() => dialog.value?.showModal());
onBeforeUnmount(() => dialog.value?.close());
</script>
<template>
  <dialog
    ref="dialog"
    class="compare"
    aria-labelledby="compare-title"
    @cancel.prevent="emit('close')"
  >
    <header>
      <h2 id="compare-title"><ListChecks :size="20" />多选{{ field }}</h2>
      <button aria-label="关闭多选" class="link" @click="emit('close')">
        <X :size="18" />
      </button>
    </header>
    <p>多选可并排比较分组。选择一项时，已配置下钻的图表会展开下一层。</p>
    <div class="lists">
      <section>
        <label
          ><Search :size="16" /><input
            type="search"
            :aria-label="'搜索可选' + field"
            :placeholder="'搜索' + field"
            v-model="query"
        /></label>
        <div class="meta">
          <small>可选 {{ matched.length }} 项</small
          ><button
            class="link"
            :disabled="
              combined.length > 20 || combined.length === chosen.length
            "
            @click="chosen = combined"
          >
            {{ combined.length > 20 ? "本页超出上限" : "全选本页" }}
          </button>
        </div>
        <div class="stack" :key="page + '-' + query" aria-label="候选值">
          <button
            v-for="v in shown"
            :key="v"
            :aria-label="'勾选' + v"
            :aria-pressed="chosen.includes(v)"
            :disabled="chosen.length >= 20 && !chosen.includes(v)"
            @click="toggle(v)"
          >
            <i><Check v-if="chosen.includes(v)" :size="12" /></i
            ><span>{{ v }}</span>
          </button>
          <p v-if="!shown.length">没有匹配值，请更换关键词</p>
        </div>
        <div class="pager" v-if="pages > 1">
          <button :disabled="!page" aria-label="上一页候选" @click="page--">
            <ChevronLeft :size="16" />
          </button>
          <small>{{ page + 1 }} / {{ pages }}</small>
          <button
            :disabled="page + 1 >= pages"
            aria-label="下一页候选"
            @click="page++"
          >
            <ChevronRight :size="16" />
          </button>
        </div>
      </section>
      <section class="picks">
        <div class="meta">
          <strong aria-live="polite">已选 {{ chosen.length }} / 20</strong
          ><button class="link" :disabled="!chosen.length" @click="chosen = []">
            清空选择
          </button>
        </div>
        <div class="stack">
          <p v-if="!chosen.length">未选择时保留此维度的全部可见值</p>
          <button
            v-for="v in chosen"
            :key="v"
            :aria-label="'移除选项' + v"
            @click="toggle(v)"
          >
            <span
              >{{ v
              }}<small v-if="dormant.includes(v)"> · 暂未匹配</small></span
            ><X :size="14" />
          </button>
        </div>
        <p v-if="dormant.length">
          暂未匹配的值仍在选择中，放宽其他条件后可重新参与计算。
        </p>
      </section>
    </div>
    <p v-if="reset.length" class="notice">
      修改{{ field }}会清除后续筛选「{{ reset.join("、") }}」。
    </p>
    <p v-if="invalid" class="notice" role="alert">
      请至少保留一个可匹配的值，或清空选择。
    </p>
    <footer>
      <button @click="emit('close')">取消</button
      ><button
        class="primary"
        :disabled="invalid || !changed"
        @click="emit('apply', chosen)"
      >
        {{ chosen.length ? "应用筛选" : "清除此维度" }}
      </button>
    </footer>
  </dialog>
</template>
<style scoped>
.compare {
  padding: 0;
  width: min(680px, calc(100vw - 24px));
  max-width: none;
  max-height: calc(100dvh - 32px);
  background: var(--panel);
  color: var(--ink);
  border: 1px solid var(--edge);
  border-radius: 14px;
  box-shadow: 0 18px 65px #15284929;
  overflow: auto;
}
.compare::backdrop {
  background: #11274b66;
}
header,
h2,
.meta,
.pager,
label,
footer {
  display: flex;
  align-items: center;
  gap: 9px;
}
header,
.meta {
  justify-content: space-between;
}
header {
  padding: 18px 20px 4px;
}
h2 {
  font-size: 18px;
  margin: 0;
  overflow-wrap: anywhere;
  min-width: 0;
}
svg,
i {
  flex-shrink: 0;
}
p {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.65;
  margin: 0;
  overflow-wrap: anywhere;
}
.compare > p {
  padding: 0 20px 14px;
}
.lists {
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  border-top: 1px solid var(--edge);
}
.lists section {
  min-width: 0;
  padding: 16px 20px;
  border: none;
  box-shadow: none;
  margin: 0;
  border-radius: 0;
}
.lists .picks {
  background: var(--bg);
  border-left: 1px solid var(--edge);
}
label {
  border: 1px solid var(--edge);
  border-radius: 7px;
  padding: 0 10px;
}
label:focus-within {
  border-color: var(--green);
}
label input {
  min-width: 0;
  flex: 1;
  margin: 0;
  border: 0;
  outline: none;
  padding: 8px 0;
}
.meta {
  min-height: 42px;
  font-size: 13px;
}
.compare button {
  min-height: 32px;
  padding: 6px 10px;
  font-size: 13px;
}
.stack {
  max-height: min(32dvh, 300px);
  overflow: auto;
  display: grid;
  gap: 5px;
}
.stack button {
  justify-content: flex-start;
  background: transparent;
  white-space: normal;
  overflow-wrap: anywhere;
  text-align: left;
  width: 100%;
  border: 1px solid transparent;
  min-height: 36px;
}
.stack button span {
  white-space: pre-wrap;
  min-width: 0;
}
.stack button:hover {
  background: var(--bg);
}
.stack button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
.stack i {
  display: grid;
  place-items: center;
  border: 1px solid var(--edge);
  border-radius: 4px;
  width: 16px;
  height: 16px;
}
.stack [aria-pressed="true"] i {
  background: var(--green);
  color: white;
}
.picks button:not(.link) {
  justify-content: space-between;
  background: var(--panel);
  border-color: var(--edge);
}
.picks .stack + p {
  margin-top: 10px;
}
.pager,
footer {
  justify-content: flex-end;
}
.pager {
  margin-top: 10px;
}
.compare .notice {
  padding: 10px 20px;
  background: var(--tint);
  color: var(--green);
}
footer {
  position: sticky;
  bottom: 0;
  padding: 14px 20px;
  background: var(--panel);
  border-top: 1px solid var(--edge);
}
@media (max-width: 600px) {
  .lists {
    grid-template-columns: minmax(0, 1fr);
  }
  .lists .picks {
    border-left: none;
    border-top: 1px solid var(--edge);
  }
  .lists section {
    padding: 10px 14px;
  }
  .stack {
    max-height: 22dvh;
  }
  .picks .stack {
    max-height: 16dvh;
  }
  header {
    padding: 12px 14px 4px;
  }
  .compare > p {
    padding: 0 14px 10px;
  }
}
</style>
