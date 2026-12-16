<script setup lang="ts">
import { useConfirmation } from "../confirmation";
import { askDiscard } from "../leave";
import { computed, onUnmounted, ref, watch, nextTick } from "vue";
import {
  ArrowLeft,
  CalendarClock,
  CalendarRange,
  ShieldOff,
  Search,
  ListChecks,
  ArrowRight,
} from "lucide-vue-next";
import { api, busy, error, run } from "../api";
import { time } from "../sources/model";
import type { Choice } from "../datasets";
import { describe, type Directory } from "./scopes";
import { label } from "./policy";
import {
  phase,
  windows,
  ordered,
  due,
  choice,
  limit,
  change,
  type Operation,
  type Review,
  type WindowName,
} from "./grantExpiry";
const confirmAction = useConfirmation();

const props = defineProps<{
  work: Directory;
  dataset: Choice;
  url: string;
  reload: (batch: string) => Promise<void>;
}>();
const emit = defineEmits<{ back: [] }>();
const now = ref(Date.now());
const tick = window.setInterval(() => {
  now.value = Date.now();
}, 30000);
onUnmounted(() => window.clearInterval(tick));
const category = ref<WindowName>("全部规则"),
  kind = ref(""),
  search = ref(""),
  page = ref(0);
const marked = ref<string[]>([]),
  operation = ref<Operation>("deadline"),
  until = ref(""),
  reason = ref("");
const report = ref<Review>(),
  reviewPane = ref<HTMLElement>();
const rows = computed(() => ordered(props.work.state.rules, now.value));
const visible = computed(() =>
  rows.value.filter(
    (r) =>
      (category.value === windows[0] ||
        phase(r, now.value) === category.value) &&
      r.subject.startsWith(kind.value) &&
      label(r.subject).includes(search.value.trim()),
  ),
);
const pageSize = 10;
const pages = computed(() =>
  Math.max(1, Math.ceil(visible.value.length / pageSize)),
);
const shown = computed(() =>
  visible.value.slice(page.value * pageSize, (page.value + 1) * pageSize),
);
const selectable = computed(() =>
  visible.value.filter((r) => r.enabled).map((r) => r.subject),
);
const all = computed(
  () =>
    selectable.value.length > 0 &&
    selectable.value.every((k) => marked.value.includes(k)),
);
const outside = computed(
  () => marked.value.filter((k) => !selectable.value.includes(k)).length,
);
const deadline = computed(() =>
  operation.value === "deadline" ? due(until.value, now.value) : null,
);
const valid = computed(
  () =>
    marked.value.length > 0 &&
    marked.value.length <= limit &&
    reason.value.trim() &&
    (operation.value === "disable" || deadline.value),
);
const restores = computed(
  () =>
    report.value?.entries.filter((i) => change(i) === "恢复授权").length || 0,
);
const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
function count(name: WindowName) {
  return name === windows[0]
    ? rows.value.length
    : rows.value.filter((r) => phase(r, now.value) === name).length;
}
watch([search, kind, category], () => (page.value = 0));
watch(pages, (n) => (page.value = Math.min(n - 1, page.value)));
watch(
  [operation, until, reason, marked, deadline],
  () => {
    report.value = undefined;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
function canLeave() {
  return (
    !(marked.value.length || reason.value || until.value) ||
    askDiscard(
      "批量修改",
      "离开后，本次的授权选择和期限设置将丢失。已生效的授权保持不变。",
    )
  );
}
defineExpose({ canLeave });
async function back() {
  if (await canLeave()) emit("back");
}
function payload() {
  return {
    base: props.work.state.revision,
    version: props.dataset.version,
    subjects: marked.value,
    operation: operation.value,
    expiresAt: deadline.value,
    reason: reason.value.trim(),
    stamp: report.value?.stamp || "",
  };
}
function preview() {
  if (!valid.value) return;
  run(async () => {
    report.value = undefined;
    report.value = await api<Review>(
      props.url + "&action=expiryPreview",
      payload(),
    );
    await nextTick();
    reviewPane.value?.scrollIntoView({ block: "start" });
  });
}
async function apply() {
  const r = report.value;
  if (!valid.value || !r) return;
  const reminder = restores.value
    ? "其中 " + restores.value + " 条已过期规则会恢复。"
    : "";
  if (
    !(await confirmAction(
      operation.value === "disable" ? "批量停用授权" : "批量修改授权期限",
      "确认" +
        (operation.value === "disable" ? "停用" : "修改") +
        "「" +
        props.dataset.name +
        "」的 " +
        r.changed +
        " 条授权？" +
        reminder +
        "此操作会更新数据集权限版本。",
      operation.value === "disable" ? "停用授权" : "修改期限",
      "warning",
    ))
  )
    return;
  run(
    async () => {
      try {
        const saved = await api<{ revision: string }>(
          props.url + "&action=expiryApply",
          payload(),
        );
        marked.value = [];
        reason.value = "";
        until.value = "";
        await props.reload(saved.revision);
      } finally {
        report.value = undefined;
      }
    },
    "已更新 " + r.changed + " 条授权，可在变更记录中核对本批次",
  );
}
</script>
<template>
  <div class="ds expiry">
    <div class="title">
      <div>
        <h1>到期管理</h1>
        <small
          >{{ dataset.name }} · v{{ dataset.version }} · 本地时区
          {{ zone }}</small
        >
      </div>
      <button :disabled="busy" @click="back">
        <ArrowLeft :size="16" />返回授权列表
      </button>
    </div>
    <fieldset :disabled="busy">
      <div class="layout">
        <section class="selection">
          <div class="dsbar">
            <h2><CalendarClock :size="18" />授权期限</h2>
            <small>仅列出本版已配置的个人和主组织规则</small>
          </div>
          <div class="filters">
            <button
              v-for="c in windows"
              :key="c"
              :aria-pressed="category === c"
              @click="category = c"
            >
              {{ c }} <b>{{ count(c) }}</b>
            </button>
          </div>
          <div class="searchline">
            <select aria-label="筛选主体类型" v-model="kind">
              <option value="">全部主体</option>
              <option value="user-">个人</option>
              <option value="org-">主组织</option>
            </select>
            <div class="find">
              <Search :size="16" /><input
                type="search"
                aria-label="搜索授权编号"
                v-model="search"
                placeholder="人员或组织编号"
              />
            </div>
          </div>
          <div class="selectbar">
            <label
              ><input
                type="checkbox"
                aria-label="全选筛选结果"
                :checked="all"
                :indeterminate="!all && outside < marked.length"
                :disabled="
                  !selectable.length ||
                  (!all && outside + selectable.length > limit)
                "
                @change="marked = choice(marked, selectable, !all)"
              />全选可操作项（{{ selectable.length }}）</label
            >
            <small v-if="outside + selectable.length > limit"
              >超出上限，请缩小筛选范围</small
            >
            <small v-else>匹配 {{ visible.length }} 条</small>
          </div>
          <div class="rows">
            <label
              v-for="r in shown"
              :key="r.subject"
              class="permission"
              :class="{
                selected: marked.includes(r.subject),
                locked: !r.enabled,
              }"
            >
              <input
                type="checkbox"
                v-model="marked"
                :aria-label="'选择' + label(r.subject)"
                :value="r.subject"
                :disabled="
                  !r.enabled ||
                  (!marked.includes(r.subject) && marked.length >= limit)
                "
              />
              <span
                ><b>{{ label(r.subject) }}</b
                ><small>{{ describe(r) }}</small></span
              >
              <span class="term"
                ><span
                  :class="{
                    attention: ['已过期', '7 天内到期'].includes(phase(r, now)),
                  }"
                  >{{ phase(r, now) }}</span
                ><small>{{
                  r.expiresAt ? time(r.expiresAt) : "无截止时间"
                }}</small></span
              >
            </label>
            <p class="nothing" v-if="!visible.length">
              {{
                rows.length
                  ? "没有符合筛选条件的规则"
                  : "暂无独立规则。请先在授权列表中为人员或组织配置范围。"
              }}
            </p>
          </div>
          <div v-if="pages > 1" class="dsbar">
            <button :disabled="!page" @click="page--">上一页</button
            >{{ page + 1 }} / {{ pages
            }}<button :disabled="page + 1 >= pages" @click="page++">
              下一页
            </button>
          </div>
          <small
            >已停用规则请从授权列表单独核对后启用。仅在发布时指定的读者请先配置独立规则。</small
          >
        </section>
        <section class="controls">
          <div class="dsbar">
            <h2>已选 {{ marked.length }} / {{ limit }}</h2>
            <button :disabled="!marked.length" @click="marked = []">
              清空选择
            </button>
          </div>
          <p class="attention" v-if="outside">
            另有 {{ outside }} 条已选规则在当前筛选范围外，将一并处理。
          </p>
          <div class="actions">
            <button
              :aria-pressed="operation === 'deadline'"
              @click="operation = 'deadline'"
            >
              <CalendarRange :size="16" />统一改期
            </button>
            <button
              :aria-pressed="operation === 'disable'"
              @click="operation = 'disable'"
            >
              <ShieldOff :size="16" />批量停用
            </button>
          </div>
          <label v-if="operation === 'deadline'"
            >新截止时间<input
              type="datetime-local"
              v-model="until"
              aria-label="新截止时间"
            />
            <small v-if="until && !deadline" class="attention"
              >请选择未来的时间</small
            >
            <small v-else
              >到点立即失效。已过期规则会在应用后恢复。</small
            ></label
          >
          <p v-else class="attention">
            停用后立即拒绝访问，保留原行列限制。停用组织规则会影响该主组织下的成员。
          </p>
          <label
            >变更原因<input
              v-model="reason"
              maxlength="120"
              aria-label="变更原因"
              placeholder="例如，盘点项目延期至下月"
            /><small>写入变更记录，请勿填写敏感信息。</small></label
          >
          <button class="primary" :disabled="!valid" @click="preview">
            <ListChecks :size="16" />预览批量变更
          </button>
        </section>
      </div>
      <section ref="reviewPane" v-if="report" class="expiry-review">
        <div class="dsbar">
          <h2>核对变更 · {{ report.changed }} 条生效</h2>
          <small
            >已选 {{ report.entries.length }} 条 · 行列和指标范围保持不变</small
          >
        </div>
        <p class="attention" v-if="restores">
          将恢复 {{ restores }} 条过期授权，请确认仍有业务需要。
        </p>
        <p>
          单条命中仅按本规则的行条件统计，未叠加个人与主组织交集、全局限制及平台角色。实际可见范围请用「按人排查」核对。
        </p>
        <article v-for="i in report.entries" :key="i.target.key">
          <div>
            <b>{{ i.target.name || label(i.target.key) }}</b
            ><small v-if="i.target.name"
              >{{ label(i.target.key) }} {{ i.target.organization }}</small
            >
          </div>
          <div>
            {{ i.before.expiresAt ? time(i.before.expiresAt) : "长期"
            }}<small v-if="i.expired">已过期</small>
          </div>
          <ArrowRight :size="15" />
          <div>
            <b>{{ change(i) }}</b
            ><small>{{
              i.after.enabled ? time(i.after.expiresAt!) : "立即拒绝访问"
            }}</small>
          </div>
          <div>命中 {{ i.matched }} 行</div>
        </article>
        <div class="dsbar confirm">
          <span>变更原因　{{ reason }}</span
          ><button
            :disabled="!valid"
            :class="operation === 'deadline' ? 'primary' : 'stop'"
            @click="apply"
          >
            确认{{ operation === "disable" ? "停用" : "改期" }}
            {{ report.changed }} 条
          </button>
        </div>
      </section>
    </fieldset>
  </div>
</template>
<style scoped>
.layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(310px, 32%);
  gap: 18px;
  align-items: start;
}
.expiry section {
  min-width: 0;
  margin: 0;
  padding: 22px;
  border: 1px solid var(--edge);
  border-radius: 12px;
  background: white;
}
.expiry .dsbar,
.selectbar,
.searchline,
.filters,
.actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.expiry .dsbar,
.selectbar {
  justify-content: space-between;
}
.filters {
  gap: 6px;
  margin-bottom: 18px;
}
.filters button {
  padding: 7px 10px;
  font-size: 13px;
}
.expiry button[aria-pressed="true"] {
  background: #edf2ff;
  color: #2446ce;
  border-color: #8099ff;
}
.searchline select {
  width: auto;
  margin: 0;
}
.searchline .find {
  flex: 1;
  min-width: 145px;
}
.selectbar {
  margin: 18px 0 6px;
}
.selectbar label {
  display: flex;
  align-items: center;
  gap: 8px;
}
.expiry input[type="checkbox"] {
  margin: 0;
  width: 16px;
  height: 16px;
  accent-color: #3657ea;
}
.rows {
  margin-bottom: 14px;
}
.permission {
  display: grid;
  grid-template-columns: 16px minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
  padding: 14px 8px;
  margin: 0;
  cursor: pointer;
  border-top: 1px solid var(--edge);
  font-weight: 400;
}
.permission.selected {
  background: #f2f6ff;
}
.permission:hover {
  background: #f5f8fb;
}
.permission.locked {
  color: var(--muted);
  cursor: default;
}
.term {
  text-align: right;
  font-size: 13px;
}
.expiry small {
  display: block;
  line-height: 1.6;
  font-weight: 400;
}
.expiry p {
  font-size: 13px;
  line-height: 1.7;
}
.attention {
  color: #a5420d;
}
.controls label {
  display: block;
  margin: 18px 0;
}
.controls input {
  margin: 6px 0;
  max-width: 100%;
  min-width: 0;
}
.controls .primary {
  width: 100%;
  justify-content: center;
}
.actions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
}
.actions button {
  padding-inline: 5px;
  justify-content: center;
}
.expiry .expiry-review {
  margin: 18px 0;
  scroll-margin-top: 18px;
}
.expiry-review article {
  display: grid;
  align-items: center;
  grid-template-columns: minmax(0, 1.4fr) 1fr 20px 1fr auto;
  gap: 14px;
  padding: 14px 0;
  border-top: 1px solid var(--edge);
}
.confirm {
  margin-top: 15px;
}
.stop {
  color: white;
  background: #b83434;
  border-color: #b83434;
}
@media (max-width: 1050px) {
  .layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 680px) {
  .expiry section {
    padding: 14px;
  }
  .permission {
    gap: 9px;
    grid-template-columns: 16px minmax(0, 1fr);
  }
  .term {
    grid-column: 2;
    text-align: left;
    display: flex;
    gap: 8px;
    align-items: center;
  }
  .expiry-review article {
    grid-template-columns: 1fr 16px 1fr;
    gap: 10px;
  }
  .expiry-review article div:first-child,
  .expiry-review article div:last-child {
    grid-column: 1/-1;
  }
}
</style>
