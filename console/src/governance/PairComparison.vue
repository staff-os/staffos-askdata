<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ArrowLeft,
  ArrowRight,
  RefreshCw,
  UsersRound,
  Search,
} from "lucide-vue-next";
import { api, busy, run } from "../api";
import { time } from "../sources/model";
import type { Choice } from "../datasets";
import { verdict, type Subject } from "./scopes";
import {
  ledger,
  filterLedger,
  explainRows,
  type PairResult,
  type Category,
} from "./pair";
import SubjectSelect from "./SubjectSelect.vue";
const props = defineProps<{
  url: string;
  dataset: Choice;
  base: string;
  initial?: Subject;
}>();
defineEmits<{ single: [person?: Subject] }>();
const selected = ref({ left: props.initial?.key ?? "user-", right: "user-" });
const sides = ["left", "right"] as const;
const categories = ["全部", "字段", "指标", "术语"] as const;
const category = ref<Category | "全部">("全部");
const diff = ref(true);
const search = ref("");
const limit = ref(20);
const data = ref<PairResult>();
const pair = computed(() => data.value?.comparison);
const entries = computed(() =>
  data.value
    ? ledger(
        data.value,
        props.dataset.fields.map((f) => f.label),
      )
    : [],
);
const changes = computed(
  () => entries.value.filter((row) => row.left !== row.right).length,
);
const filtered = computed(() =>
  filterLedger(entries.value, category.value, diff.value, search.value),
);
const ready = computed(
  () =>
    sides.every((side) => selected.value[side] !== "user-") &&
    selected.value.left !== selected.value.right,
);
let serial = 0;
function compare() {
  const current = ++serial;
  data.value = undefined;
  if (!ready.value) return;
  void run(async () => {
    const result = await api<PairResult>(props.url + "&action=comparePeople", {
      ...selected.value,
      version: props.dataset.version,
      base: props.base,
    });
    if (current === serial) data.value = result;
  });
}
watch([category, diff, search, data], () => (limit.value = 20));
watch(
  selected,
  () => {
    search.value = "";
    diff.value = true;
    category.value = "全部";
    compare();
  },
  { deep: true },
);
</script>
<template>
  <div class="scope-comparison">
    <button class="link" :disabled="busy" @click="$emit('single')">
      <ArrowLeft :size="16" />返回按人排查
    </button>
    <div class="title">
      <div>
        <h1>双人权限对照</h1>
        <small>{{ dataset.name }} · v{{ dataset.version }} · 只读核对</small>
      </div>
      <button :disabled="busy || !ready" @click="compare">
        <RefreshCw :size="16" />重新对照
      </button>
    </div>
    <div class="people">
      <section
        class="pair-side"
        v-for="side in sides"
        :key="side"
        :aria-label="side === 'left' ? '人员 A' : '人员 B'"
      >
        <div class="cap">
          <h2>
            <span class="letter">{{ side === "left" ? "A" : "B" }}</span
            >{{ side === "left" ? "排查人员" : "对照人员" }}
          </h2>
          <button
            v-if="pair"
            class="link"
            :disabled="busy"
            @click="$emit('single', pair[side].target)"
          >
            单独排查<ArrowRight :size="14" />
          </button>
        </div>
        <fieldset :disabled="busy">
          <SubjectSelect
            v-model="selected[side]"
            :url="url"
            kind="user"
            directory
            inspect
            :existing="[selected[side === 'left' ? 'right' : 'left']]"
            :locked="false"
            :confirmed="
              pair?.[side].target ??
              (side === 'left' && initial?.key === selected.left
                ? initial
                : undefined)
            "
          />
        </fieldset>
        <template v-if="pair">
          <div class="verdict">
            <strong :class="{ blocked: !pair[side].range.enabled }">{{
              verdict(pair[side].range)
            }}</strong
            ><span>{{ pair[side].range.source }}</span>
          </div>
          <p>
            {{ pair[side].globalReason
            }}<template v-if="pair[side].minimum">
              · 最小样本 {{ pair[side].minimum }} 行</template
            >
          </p>
          <p
            class="reason"
            v-for="reason in pair[side].range.reasons"
            :key="reason"
          >
            {{ reason }}
          </p>
        </template>
      </section>
    </div>
    <template v-if="data && pair">
      <section class="coverage" aria-live="polite">
        <div class="cap">
          <h2>{{ explainRows(pair) }}</h2>
          <small>{{ time(data.checkedAt) }} 核对</small>
        </div>
        <div
          class="stripes"
          aria-hidden="true"
          v-if="pair.leftOnly + pair.common + pair.rightOnly"
        >
          <i
            v-for="key in ['leftOnly', 'common', 'rightOnly'] as const"
            :key="key"
            :style="{ flex: pair[key] }"
          ></i>
        </div>
        <div class="counts">
          <span
            >仅 A 可见 <b>{{ pair.leftOnly }}</b> 行</span
          ><span
            >共同可见 <b>{{ pair.common }}</b> 行</span
          ><span
            >仅 B 可见 <b>{{ pair.rightOnly }}</b> 行</span
          >
        </div>
        <p>
          按行权限和最小样本限制后的记录核对，脱敏不会合并记录。实际登录、入口与问数操作还需平台角色。
        </p>
      </section>
      <section class="ledger">
        <div class="cap">
          <h2>
            访问范围 <small>{{ changes }} 项差异</small>
          </h2>
          <label class="toggle"
            ><input type="checkbox" v-model="diff" />只看差异</label
          >
        </div>
        <div class="bar">
          <div class="tabs" role="group" aria-label="按类型筛选">
            <button
              v-for="key in categories"
              :key="key"
              :aria-pressed="category === key"
              :disabled="!data.definitions && key !== '字段' && key !== '全部'"
              @click="category = key"
            >
              {{ key }}
            </button>
          </div>
          <label class="lookup"
            ><Search :size="16" /><input
              v-model="search"
              type="search"
              aria-label="检索对照项目"
              placeholder="搜索字段、指标或术语"
          /></label>
        </div>
        <p v-if="!data.definitions">当前账号没有定义读取权限，仅对照字段。</p>
        <p v-else>指标与术语仅列出至少一方可用的项目。</p>
        <table v-if="filtered.length">
          <thead>
            <tr>
              <th>项目</th>
              <th>A · {{ pair.left.target.name || pair.left.target.code }}</th>
              <th>
                B · {{ pair.right.target.name || pair.right.target.code }}
              </th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in filtered.slice(0, limit)"
              :key="row.category + ':' + row.name"
              :class="{ changed: row.left !== row.right }"
            >
              <td>
                <small>{{ row.category }}</small
                >{{ row.name }}
              </td>
              <td v-for="side in sides" :key="side">
                <span
                  :class="{
                    ok: ['可见', '可用'].includes(row[side]),
                    masked: row[side] === '脱敏',
                  }"
                  >{{ row[side] }}</span
                >
              </td>
            </tr>
          </tbody>
        </table>
        <div class="nothing" v-else>
          {{
            !changes && diff
              ? "当前字段和可用定义没有差异，行范围请看上方。"
              : "当前筛选下没有匹配项目。"
          }}
        </div>
        <div class="cap foot">
          <small
            >已显示 {{ Math.min(limit, filtered.length) }} /
            {{ filtered.length }} 项</small
          ><button v-if="limit < filtered.length" @click="limit += 20">
            再看 20 项
          </button>
        </div>
      </section>
    </template>
    <section class="waiting" v-else>
      <UsersRound :size="32" />
      <h2>
        {{
          busy
            ? "正在核对两人的有效权限"
            : ready
              ? "未取得对照结果"
              : "选择两名不同人员后自动对照"
        }}
      </h2>
      <p>
        {{
          ready && !busy
            ? "请核对人员状态和授权版本后重试。"
            : "比较可见记录、字段、指标与术语，不会更改任何授权。"
        }}
      </p>
    </section>
  </div>
</template>
<style scoped>
.scope-comparison {
  container-type: inline-size;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
section {
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 10px;
  padding: 18px 22px;
  min-width: 0;
}
.pair-side :deep(.subject-identity) {
  flex-wrap: wrap;
}
.pair-side :deep(.subject-identity > div) {
  flex: 1 1 160px;
  min-width: 0;
}
.people {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.cap,
.bar,
.verdict,
h2,
.toggle,
.lookup,
.tabs {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.cap,
.bar {
  justify-content: space-between;
}
h2 {
  font-size: 16px;
  margin: 0;
}
h2 small {
  font-weight: 400;
}
.letter {
  display: grid;
  place-items: center;
  height: 25px;
  width: 25px;
  border-radius: 6px;
  color: white;
  background: #365bd9;
  font-size: 14px;
}
.pair-side:last-child .letter,
.stripes i:last-child,
.counts span:last-child:before {
  background: #7a50bc;
}
fieldset {
  border: 0;
  min-width: 0;
  margin: 0;
  padding: 0;
}
.verdict strong {
  font-size: 18px;
  color: #2748ac;
}
.verdict strong.blocked,
.reason {
  color: #a33b24;
}
p,
.verdict span,
.counts {
  font-size: 13px;
  color: #51647b;
  line-height: 1.7;
}
p {
  margin: 8px 0 0;
}
.ledger,
.coverage,
.waiting {
  margin-top: 16px;
}
.stripes {
  display: flex;
  height: 12px;
  overflow: hidden;
  border-radius: 4px;
  margin: 18px 0 4px;
}
.stripes i,
.counts span:before {
  background: #365bd9;
}
.stripes i:nth-child(2),
.counts span:nth-child(2):before {
  background: #168271;
}
.counts {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 14px;
  margin: 9px 0;
}
.counts span:before {
  content: "";
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 2px;
  margin-right: 7px;
}
.counts b {
  font-size: 17px;
  color: var(--ink);
}
.bar {
  margin-top: 14px;
}
.tabs {
  gap: 4px;
}
.tabs button {
  border: 1px solid transparent;
  padding: 6px 12px;
}
.tabs button[aria-pressed="true"] {
  background: #ecf1ff;
  color: #2445b2;
  font-weight: 600;
}
.toggle input {
  width: 16px;
  height: 16px;
}
.lookup {
  position: relative;
  max-width: 100%;
}
.lookup svg {
  position: absolute;
  left: 11px;
  color: #637691;
}
.lookup input {
  padding-left: 34px;
  width: 256px;
  max-width: 100%;
}
table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  margin-top: 12px;
  font-size: 14px;
}
th,
td {
  text-align: left;
  padding: 11px 14px;
  border-bottom: 1px solid var(--edge);
  white-space: normal;
}
th {
  background: #f3f6fb;
}
td small {
  margin-right: 9px;
}
.changed span {
  background: #f1f3f7;
  color: #495773;
  padding: 3px 7px;
  border-radius: 4px;
}
.changed .ok {
  background: #e7f7f2;
  color: #126953;
}
.changed .masked {
  background: #fff3da;
  color: #8f5605;
}
.foot {
  margin-top: 12px;
}
.waiting,
.nothing {
  padding: 44px 10px;
  text-align: center;
  color: #536686;
}
.waiting h2 {
  justify-content: center;
  margin-top: 12px;
}
@container (max-width:800px) {
  .pair-side :deep(.subject-identity) {
    flex-wrap: wrap;
  }
  .pair-side :deep(.subject-identity > div) {
    flex: 1 1 160px;
    min-width: 0;
  }
  .people {
    grid-template-columns: 1fr;
  }
  section {
    padding: 14px;
  }
  .lookup,
  .lookup input {
    width: 100%;
  }
  th,
  td {
    font-size: 13px;
    padding: 9px 3px;
  }
  td small {
    display: block;
  }
  .tabs button {
    padding: 6px 8px;
  }
  .changed span {
    padding: 2px 3px;
  }
  .counts {
    flex-direction: column;
  }
}
</style>
