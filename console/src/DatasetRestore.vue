<script setup lang="ts">
import { computed, ref } from "vue";
import {
  ArrowLeft,
  ArrowRight,
  History,
  LockKeyhole,
  ChevronRight,
} from "lucide-vue-next";
import { api, busy, run, error } from "./api";
import { operations, type Head } from "./datasets";
import { time } from "./sources/model";
import {
  compareFields,
  fresh,
  ready,
  type VersionPage,
  type Review,
} from "./datasetRestore";
import QualityReport from "./QualityReport.vue";

const props = defineProps<{
  head: Head;
  first: VersionPage;
  publish: boolean;
  finish: () => Promise<void>;
}>();
const emit = defineEmits<{ close: [] }>();
const page = ref(props.first),
  number = ref(1),
  review = ref<Review>(),
  draft = ref(fresh());
const base = { id: props.head.id, version: props.head.version };
const controls = computed(
  () => review.value?.history.fields.filter((f) => f.control) ?? [],
);
function reset() {
  error.value = "";
  review.value = undefined;
  draft.value = fresh();
  window.scrollTo(0, 0);
}
async function load(n: number) {
  page.value = await api<VersionPage>("datasets/validate?versions=list", {
    ...base,
    page: n,
  });
  number.value = n;
  reset();
}
async function preview(target: number) {
  reset();
  review.value = await api<Review>("datasets/validate?versions=preview", {
    ...base,
    target,
  });
}
async function restore() {
  const r = review.value,
    d = draft.value;
  if (!r || !ready(r, d)) return;
  await api("datasets/publish?versions=restore", {
    ...base,
    target: r.history.version,
    digest: r.digest,
    ...d,
    rows: Number(d.rows),
    total: d.total.trim(),
    calculatedTotal: d.calculatedTotal.trim(),
    reason: d.reason.trim(),
  });
  reset();
  await props.finish();
}
</script>
<template>
  <div class="restore">
    <button
      class="link"
      :disabled="busy"
      @click="review ? reset() : emit('close')"
    >
      <ArrowLeft :size="16" />{{ review ? "返回历史版本" : "返回数据集" }}
    </button>
    <div class="title">
      <div>
        <h1>{{ review ? "核对恢复内容" : "历史版本" }}</h1>
        <p>{{ head.spec.name }} · 当前 v{{ head.version }}</p>
      </div>
      <span class="badge"
        ><History :size="16" />
        {{
          review ? "恢复为 v" + (head.version + 1) : "保留每次发布记录"
        }}</span
      >
    </div>
    <template v-if="!review">
      <section class="paper">
        <h2>发布记录</h2>
        <p>选择结账时的快照，核对后另存为新版本。原版本会保留。</p>
        <p v-if="page.boundary">
          仅展示 v{{ page.boundary }} 之后连续有效的本人版本。
        </p>
        <div v-for="e in page.entries" :key="e.version" class="entry">
          <div>
            <strong>v{{ e.version }}</strong
            ><span v-if="e.version === head.version" class="badge">当前</span>
          </div>
          <div>
            <b
              >{{ e.operation
              }}{{ e.note ? " · 来自 v" + e.note.target : "" }}</b
            ><small>{{ time(e.time) }}</small>
            <p v-if="e.note">{{ e.note.reason }}</p>
          </div>
          <span
            >{{ e.rows.toLocaleString() }} 行 ·
            {{ e.groups.toLocaleString() }} 组</span
          >
          <button
            v-if="e.version !== head.version"
            :disabled="busy"
            @click="run(() => preview(e.version))"
          >
            核对 v{{ e.version }}<ChevronRight :size="15" />
          </button>
        </div>
        <p v-if="number === 1 && page.entries.length === 1">
          还没有可恢复的旧版。下次发布后可在这里核对。
        </p>
        <div v-if="page.more || number > 1" class="pager">
          <button
            :disabled="busy || number === 1"
            @click="run(() => load(number - 1))"
          >
            上一页</button
          >第 {{ number }} 页<button
            :disabled="busy || !page.more"
            @click="run(() => load(number + 1))"
          >
            下一页
          </button>
        </div>
      </section>
    </template>
    <template v-else>
      <section class="paper">
        <h2>字段与合计</h2>
        <p>
          按字段名称对照两次发布的快照。数值列展示合计，问数时仍按各自的汇总方式计算。
        </p>
        <div class="compare caption">
          <b>字段</b>
          <div
            v-for="(side, i) in [review.current, review.history]"
            :key="side.version"
          >
            <b>{{ i ? "拟恢复" : "当前" }} v{{ side.version }}</b
            ><small>{{ side.rows }} 行 · {{ side.groups }} 组</small>
          </div>
        </div>
        <div
          v-for="line in compareFields(review)"
          :key="line.label"
          class="compare"
        >
          <div>
            <b>{{ line.label }}</b
            ><small v-if="line.change" class="mark">{{ line.change }}</small>
          </div>
          <div v-for="(f, i) in line.sides" :key="i">
            <template v-if="f">
              <strong>{{
                f.role === "number"
                  ? (f.sum ?? "无数值")
                  : f.role === "day"
                    ? "日期"
                    : "维度"
              }}</strong>
              <small
                >{{ f.role === "number" ? operations[f.op] + " · " : ""
                }}{{ f.definition }}</small
              > </template
            ><span v-else>—</span>
          </div>
        </div>
        <p v-if="review.missingSchema">
          此版缺少源列类型记录。恢复后需先全量更新才能追加。
        </p>
        <QualityReport
          :report="review.quality"
          :after="head.spec.quality"
          :changed="false"
        />
      </section>
      <section class="paper">
        <h2><LockKeyhole :size="18" />恢复后仅自己可见</h2>
        <p>
          保留当前名称与质量规则。当前 {{ review.readers }} 位指定读者、{{
            review.rules
          }}
          条行列授权需重新核对。词典、指标、收藏与看板仍绑定原版。
        </p>
        <p>
          将恢复 v{{ review.history.version }}
          当时的全部数据，包括后来移除或更正的记录。旧批次不能在新版单独修改。
        </p>
        <template v-if="publish && review.quality?.passed !== false">
          <h3>按独立账单复核</h3>
          <div class="controls">
            <label
              >历史行数<input
                v-model="draft.rows"
                inputmode="numeric"
                placeholder="填入结账行数"
            /></label>
            <template v-for="field in controls" :key="field.label"
              ><label v-if="field.control"
                >历史{{ field.label }}合计<input
                  v-model="draft[field.control]"
                  inputmode="decimal"
                  placeholder="填入账单合计" /></label
            ></template>
          </div>
          <label
            >恢复原因<input
              v-model="draft.reason"
              maxlength="160"
              placeholder="填写 4 至 160 字，请勿包含敏感信息"
          /></label>
          <div class="confirm">
            <label
              ><input
                type="checkbox"
                v-model="draft.confirm"
              />确认整版恢复并重新授权</label
            >
            <button
              class="primary"
              :disabled="busy || !ready(review, draft)"
              @click="run(restore, '已恢复为私有新版，请重新核对授权')"
            >
              恢复为 v{{ head.version + 1 }}<ArrowRight :size="16" />
            </button></div
        ></template>
        <p v-else-if="!publish">请联系管理员开通发布权限。</p>
      </section>
    </template>
  </div>
</template>
<style scoped>
.restore {
  max-width: 1080px;
  margin: auto;
}
.paper {
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 12px;
  padding: 22px;
  margin-bottom: 16px;
}
p,
small {
  color: var(--muted);
  line-height: 1.65;
}
small {
  display: block;
  font-size: 13px;
  margin-top: 3px;
}
.entry,
.compare,
.controls {
  display: grid;
  gap: 14px;
  align-items: center;
}
.entry,
.compare {
  border-top: 1px solid var(--edge);
  padding: 14px 10px;
}
.entry {
  grid-template-columns: 120px minmax(0, 1fr) 175px 118px;
}
.badge,
.pager,
.confirm,
.confirm label {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.badge {
  display: inline-flex;
  color: var(--accent);
  background: var(--tint);
  font-size: 13px;
  padding: 4px 8px;
  border-radius: 6px;
  margin-left: 8px;
}
.pager,
.confirm {
  justify-content: space-between;
  margin-top: 18px;
}
.compare {
  grid-template-columns: 1fr 1.4fr 1.4fr;
}
.caption {
  background: var(--bg);
  border-radius: 6px;
  border: 0;
}
.mark,
.compare > div:last-child strong,
.caption > div:last-child b {
  color: var(--accent);
}
.controls {
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr));
  margin: 14px 0;
}
label {
  display: grid;
  gap: 7px;
  min-width: 0;
}
input:not([type="checkbox"]) {
  width: 100%;
  min-width: 0;
}
.confirm input {
  width: 16px;
  height: 16px;
}
@media (max-width: 760px) {
  .paper {
    padding: 14px;
  }
  .entry,
  .compare {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    padding: 12px 0;
    gap: 10px;
    font-size: 14px;
  }
  .entry > div:nth-child(2),
  .compare > div:first-child {
    grid-column: span 2;
  }
  .entry > div:first-child {
    grid-column: span 2;
  }
  .caption > b {
    display: none;
  }
  .caption {
    padding: 10px 4px;
  }
  .confirm button {
    width: 100%;
  }
}
</style>
