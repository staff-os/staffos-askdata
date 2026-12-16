<script setup lang="ts">
import { useConfirmation } from "../confirmation";
import { askDiscard, afterLeave } from "../leave";
import { ref, computed, watch } from "vue";
import {
  ArrowLeft,
  ArrowRight,
  Columns2,
  ListChecks,
  ShieldCheck,
  ShieldOff,
} from "lucide-vue-next";
import { api, busy, error, run } from "../api";
import { describe as role } from "../termTransfer";
import type { Choice } from "../datasets";
import { time } from "../sources/model";
import { label } from "./policy";
import { describe, status, type Directory, type GrantSource } from "./scopes";
import {
  drop,
  fieldIssue,
  mapFields,
  missingValues,
  replacements,
  type GrantPreview,
} from "./grantTransfer";
const confirmAction = useConfirmation();
const props = defineProps<{
  source: GrantSource;
  work: Directory;
  dataset: Choice;
  url: string;
  reload: () => Promise<void>;
}>();
const emit = defineEmits<{ back: [] }>();
const pairs = ref(mapFields(props.source, props.dataset.fields));
const fixes = ref(missingValues(pairs.value, props.work.options));
const report = ref<GrantPreview>();
const modified = ref(false);
const search = ref(""),
  kind = ref(""),
  page = ref(0);
const users = props.source.rules.filter((r) =>
  r.subject.startsWith("user-"),
).length;
const unmatched = computed(() =>
  props.dataset.fields
    .filter((f) => !pairs.value.some((m) => m.target === f.label))
    .map((f) => f.label),
);
const problem = computed(
  () =>
    fieldIssue(pairs.value) ||
    (fixes.value.some((f) => !f.choices.includes(f.value))
      ? "请替换失效的行条件值"
      : ""),
);
const entries = computed(() =>
  props.source.rules
    .map((old, i) => ({ old, next: report.value?.entries[i] }))
    .filter(
      ({ old }) =>
        old.subject.startsWith(kind.value) &&
        label(old.subject).includes(search.value.trim()),
    ),
);
const shown = computed(() =>
  entries.value.slice(page.value * 10, page.value * 10 + 10),
);
watch([search, kind], () => {
  page.value = 0;
});
watch(
  pairs,
  () => {
    const rows = missingValues(pairs.value, props.work.options);
    for (const r of rows)
      r.value =
        fixes.value.find(
          (v) =>
            v.field === r.field && v.old === r.old && v.target === r.target,
        )?.value ?? "";
    fixes.value = rows;
  },
  { deep: true, flush: "sync" },
);
watch(
  [pairs, fixes],
  () => {
    modified.value = true;
    report.value = undefined;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
function canLeave() {
  return (
    !modified.value ||
    askDiscard("授权匹配", "离开后，本次调整的授权匹配将丢失。")
  );
}
defineExpose({ canLeave });
function payload() {
  return {
    version: props.dataset.version,
    sourceVersion: props.source.version,
    base: props.work.state.revision,
    mapping: Object.fromEntries(
      pairs.value.map((p) => [p.field.label, p.target]),
    ),
    values: replacements(fixes.value),
    stamp: report.value?.stamp || "",
  };
}
function preview() {
  run(async () => {
    report.value = await api<GrantPreview>(
      props.url + "&action=transferPreview",
      payload(),
    );
    search.value = "";
    kind.value = "";
    page.value = 0;
  });
}
async function apply() {
  if (
    !report.value ||
    problem.value ||
    !(await confirmAction(
      "导入旧版授权",
      "确认将全部 " +
        props.source.rules.length +
        " 条授权以停用状态导入「" +
        props.dataset.name +
        "」？需另行预览并启用，筛选不影响导入范围。",
      "导入并停用",
      "warning",
    ))
  )
    return;
  run(async () => {
    try {
      await api(props.url + "&action=transferApply", payload());
    } finally {
      report.value = undefined;
    }
    modified.value = false;
    await props.reload();
  }, "已整批导入，所有规则均已停用。请逐项核对后启用。");
}
</script>
<template>
  <div class="ds regrant">
    <div class="title">
      <div>
        <h1>核对旧版授权</h1>
        <small
          >{{ dataset.name }} · 数据集 v{{ source.version }} → v{{
            dataset.version
          }}</small
        >
      </div>
      <button
        :disabled="busy"
        @click="afterLeave(canLeave(), () => emit('back'))"
      >
        <ArrowLeft :size="15" />返回授权列表
      </button>
    </div>
    <fieldset :disabled="busy">
      <div class="notice-box">
        <ShieldOff :size="20" />
        <div>
          <b>整批导入后全部停用</b>
          <p>
            包含 {{ users }} 名人员和
            {{ source.rules.length - users }}
            个主组织。不会立即开放数据。请在导入后逐项核对有效期、组织和实际可见范围。
          </p>
        </div>
      </div>
      <section>
        <div class="dsbar">
          <h2><Columns2 :size="16" />字段与访问限制</h2>
          <small
            >{{ pairs.length }} 个原字段 ·
            {{ dataset.fields.length }} 个本版字段</small
          >
        </div>
        <p>同名同角色已预选。行条件字段必须匹配，隐藏和脱敏跟随对应字段。</p>
        <div v-for="p in pairs" :key="p.field.label" class="pair">
          <div>
            <b>{{ p.field.label }}</b
            ><small>{{ role(p.field) }}</small>
          </div>
          <div class="usage">
            <small v-if="p.required.length"
              >行条件 · {{ p.required.length }} 个值</small
            >
            <small v-if="p.hidden">隐藏 · {{ p.hidden }} 条</small
            ><small v-if="p.masked">脱敏 · {{ p.masked }} 条</small>
            <small v-if="!p.required.length && !p.hidden && !p.masked"
              >无直接限制</small
            >
          </div>
          <ArrowRight :size="16" />
          <select
            v-model="p.target"
            :aria-label="'匹配授权字段 ' + p.field.label"
          >
            <option value="">
              {{ p.choices.length ? "选择本版字段" : "没有同角色字段" }}
            </option>
            <option v-for="f in p.choices" :key="f.label" :value="f.label">
              {{ f.label }} · {{ role(f) }}
            </option>
            <option v-if="!p.required.length" :value="drop">
              不沿用此字段
            </option>
          </select>
        </div>
        <div class="summary" v-if="unmatched.length">
          未匹配的本版字段将全部隐藏　{{ unmatched.join("、") }}
        </div>
      </section>
      <section v-if="fixes.length">
        <h2>修复失效的行条件值</h2>
        <p>
          同一旧值只需替换一次，应用到所有引用。请按实际业务对应关系选择，不能直接删除行条件。
        </p>
        <div
          class="pair"
          v-for="(f, i) in fixes"
          :key="JSON.stringify([f.field, f.old])"
        >
          <div>
            <b>{{ f.old }}</b
            ><small>原字段 · {{ f.field }}</small>
          </div>
          <small>本版 · {{ f.target }}</small
          ><ArrowRight :size="16" />
          <div>
            <input
              :aria-label="'替换 ' + f.field + ' ' + f.old"
              v-model="f.value"
              :list="'replacement-' + i"
              placeholder="选择或输入完整值"
            />
            <datalist :id="'replacement-' + i">
              <option
                v-for="v in f.choices.slice(0, 100)"
                :key="v"
                :value="v"
              />
            </datalist>
            <small class="warning" v-if="!f.choices.includes(f.value)">{{
              f.choices.length
                ? "请选择本版有效值，最多提示 100 个"
                : "此字段没有可用值，请重新匹配"
            }}</small>
          </div>
        </div>
      </section>
      <section class="checks">
        <div class="dsbar">
          <h2><ListChecks :size="17" />逐项核对</h2>
          <div class="filter">
            <select v-model="kind" aria-label="筛选原授权类型">
              <option value="">全部对象</option>
              <option value="user-">人员</option>
              <option value="org-">主组织</option></select
            ><input
              type="search"
              placeholder="按编号查找"
              aria-label="查找原授权"
              v-model="search"
            />
          </div>
        </div>
        <p>
          只保留原规则允许且两版均已登记的指标编码，后续新增指标需要另行开放。命中行数按单条规则计算，不含组织交集和全局策略。
        </p>
        <article v-for="{ old, next } in shown" :key="old.subject">
          <div>
            <strong>{{ label(old.subject) }}</strong
            ><small>原状态 · {{ status(old) }}</small
            ><small>{{
              old.expiresAt ? "截至 " + time(old.expiresAt) : "长期有效"
            }}</small>
          </div>
          <div><small>原规则</small>{{ describe(old) }}</div>
          <div v-if="next">
            <small>拟导入 · 已停用 · 条件命中 {{ next.matched }} 行</small
            >{{ describe(next.rule) }}
          </div>
          <small v-else>预览后查看本版规则</small>
        </article>
        <div class="dsbar">
          <small
            >匹配 {{ entries.length }} / {{ source.rules.length }} 条 ·
            筛选只影响显示</small
          >
          <div class="filter" v-if="entries.length > 10">
            <button :disabled="!page" @click="page--">上一页</button
            >{{ page + 1 }} / {{ Math.ceil(entries.length / 10)
            }}<button
              :disabled="(page + 1) * 10 >= entries.length"
              @click="page++"
            >
              下一页
            </button>
          </div>
        </div>
      </section>
      <div class="dsfoot">
        <div aria-live="polite" :class="{ warning: !!problem }">
          {{
            problem ||
            (report
              ? "导入 " + report.entries.length + " 条 · 立即启用 0 条"
              : "尚未写入任何规则")
          }}
        </div>
        <button
          v-if="!report"
          class="primary"
          :disabled="!!problem"
          @click="preview"
        >
          预览全部授权
        </button>
        <button v-else class="primary" @click="apply">
          <ShieldCheck :size="16" />全部导入并停用
        </button>
      </div>
    </fieldset>
  </div>
</template>
<style scoped>
.regrant {
  max-width: 1110px;
  margin: auto;
  font-size: 14px;
}
.notice-box,
section,
.dsfoot {
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 10px;
  padding: 18px 22px;
  margin-bottom: 14px;
}
.notice-box,
.filter {
  display: flex;
  align-items: center;
  gap: 12px;
}
.notice-box {
  background: var(--tint);
  color: var(--green);
  align-items: start;
}
.notice-box svg {
  flex: none;
}
.notice-box p {
  margin: 5px 0 0;
}
section p,
small {
  color: var(--muted);
  line-height: 1.65;
  font-size: 13px;
}
small {
  display: block;
}
.pair,
article {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) 18px minmax(0, 1.6fr);
  align-items: center;
  gap: 16px;
  border-top: 1px solid var(--edge);
  padding: 13px 0;
  line-height: 1.65;
}
article {
  grid-template-columns: minmax(0, 0.65fr) minmax(0, 1fr) minmax(0, 1fr);
  align-items: start;
}
article:last-of-type {
  border-bottom: 1px solid var(--edge);
  margin-bottom: 14px;
}
.regrant select,
.regrant input {
  width: 100%;
  margin: 0;
  min-width: 0;
}
.summary {
  background: var(--bg);
  padding: 12px;
}
.filter {
  gap: 8px;
}
.filter select {
  width: 132px;
}
.filter input {
  width: 178px;
}
.warning {
  color: #ad411c;
}
:root[data-theme="dark"] .warning {
  color: #ffad87;
}
.dsfoot {
  position: sticky;
  bottom: 0;
  z-index: 1;
  gap: 10px;
}
@media (max-width: 730px) {
  .notice-box,
  section,
  .dsfoot {
    padding: 13px;
  }
  .pair,
  article {
    grid-template-columns: minmax(0, 1fr);
    gap: 7px;
  }
  .pair svg {
    display: none;
  }
  .filter,
  .dsfoot button {
    width: 100%;
  }
  .filter select,
  .filter input {
    width: 0;
    flex: 1;
  }
}
</style>
