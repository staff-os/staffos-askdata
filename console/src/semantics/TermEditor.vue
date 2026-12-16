<script setup lang="ts">
import { askDiscard, afterLeave } from "../leave";
import { computed, ref, watch, onBeforeUnmount, onMounted } from "vue";
import { ArrowLeft, Calculator, Send, TriangleAlert } from "lucide-vue-next";
import { api, busy, run, allowed, type Catalog } from "../api";
import { money } from "../format";
import { type Entry, type Trial, type Book, tree } from "./book";
import TermDiff from "./TermDiff.vue";
const props = defineProps<{
  cat: Catalog;
  initial: Entry;
  book: Book;
  entries: Entry[];
  saved: (stage: string, key: string) => Promise<void>;
}>();
const emit = defineEmits<{ close: [] }>();
const form = ref({ ...props.initial.rule }),
  words = ref(form.value.aliases.join("，")),
  filter = ref(form.value.condition?.value || "");
const body = computed(() => ({
  ...form.value,
  aliases: words.value
    .split(/[,，、]/)
    .map((w) => w.trim())
    .filter(Boolean),
  condition: filter.value
    ? {
        field: props.cat.regions.includes(filter.value) ? "region" : "channel",
        value: filter.value,
      }
    : null,
}));
const baseline = ref(JSON.stringify(body.value));
const dirty = computed(() => JSON.stringify(body.value) !== baseline.value);
function canLeave() {
  return (
    !dirty.value ||
    askDiscard("术语修改", "离开后，本次未保存的术语修改将丢失。")
  );
}
defineExpose({ canLeave });
function protect(event: BeforeUnloadEvent) {
  if (dirty.value) {
    event.preventDefault();
    event.returnValue = true;
  }
}
onMounted(() => window.addEventListener("beforeunload", protect));
onBeforeUnmount(() => window.removeEventListener("beforeunload", protect));
const trial = ref<Trial>();
watch(body, () => (trial.value = undefined), { deep: true });
const locked = !!props.initial.rule.key;
const current = computed(() =>
  props.book.active.find((v) => v.rule.key === form.value.key),
);
const duplicate = computed(
  () =>
    !locked &&
    (props.cat.metrics[form.value.key] ||
      props.entries.some((e) => e.rule.key === form.value.key)),
);
const validKey = computed(() => /^[a-z][a-z0-9_]{0,31}$/.test(form.value.key));
const ready = computed(
  () => validKey.value && !duplicate.value && !!form.value.name,
);
const complete = computed(
  () =>
    ready.value &&
    [
      form.value.domain,
      form.value.owner,
      form.value.description,
      form.value.objectName,
      form.value.example,
      form.value.counterexample,
    ].every(Boolean),
);
const mayTry = computed(
  () =>
    allowed(props.cat, "definition:preview") && allowed(props.cat, "query:run"),
);
async function preview() {
  if (!mayTry.value || !complete.value) return;
  trial.value = undefined;
  trial.value = await api<Trial>("definitions/preview", body.value);
}
async function persist(submit: boolean) {
  const path = submit ? "term&stamp=" + trial.value?.stamp : "draft";
  const result = await api<Entry>("definitions?action=" + path, body.value);
  baseline.value = JSON.stringify(body.value);
  await props.saved(
    submit ? "待复核" : "草稿",
    submit ? result.id : "draft-" + form.value.key,
  );
}
</script>
<template>
  <button
    class="link"
    @click="afterLeave(canLeave(), () => emit('close'))"
    :disabled="busy"
  >
    <ArrowLeft :size="16" />返回术语目录
  </button>
  <h1>{{ locked ? "编辑术语" : "新建术语" }}</h1>
  <form class="tm-editor" @submit.prevent="run(preview)">
    <fieldset :disabled="busy">
      <h2>业务定义</h2>
      <div class="grid">
        <label
          >术语名称<input
            v-model.trim="form.name"
            required
            maxlength="32"
            placeholder="如，门店净收入"
            autofocus
        /></label>
        <label
          >术语编码<input
            v-model.trim="form.key"
            required
            :readonly="locked"
            maxlength="32"
            placeholder="如，store_net"
          />
          <small v-if="duplicate" class="tm-warning"
            >编码已使用，请从原词条编辑新版本。</small
          >
          <small v-else-if="form.key && !validKey" class="tm-warning"
            >小写字母开头，可用数字和下划线。</small
          ></label
        >
        <label
          >业务域<input
            v-model.trim="form.domain"
            required
            list="tm-domains"
            placeholder="如，经营/零售"
          /><datalist id="tm-domains">
            <option v-for="[path] in tree(entries)" :key="path" :value="path" />
          </datalist>
          <small>输入新路径可建域，用 / 分级，最多三级。</small></label
        >
        <label
          >责任人<input
            v-model.trim="form.owner"
            required
            maxlength="160"
            placeholder="业务负责人或团队"
        /></label>
      </div>
      <label
        >同义词（选填）<input
          v-model="words"
          placeholder="用逗号分隔，例如，门店业绩，线下业绩"
      /></label>
      <label
        >业务定义<textarea
          v-model.trim="form.description"
          required
          rows="2"
          maxlength="160"
          placeholder="说清楚统计哪些业务，排除哪些情况。"
        />
      </label>
      <div class="grid">
        <label
          >示例问法<input
            v-model.trim="form.example"
            required
            maxlength="160"
            placeholder="上周门店业绩是多少"
        /></label>
        <label
          >反例<input
            v-model.trim="form.counterexample"
            required
            maxlength="160"
            placeholder="线上成交额"
        /></label>
      </div>
      <h2>计算依据</h2>
      <div class="grid">
        <label
          >业务对象<input
            v-model.trim="form.objectName"
            required
            maxlength="60"
          /><small>每条记录代表一笔成功收款或退款。</small></label
        >
        <label
          >引用口径<select v-model="form.left" required>
            <option
              v-for="(v, k) in cat.metrics"
              :key="k"
              :value="k"
              :disabled="k === form.key"
            >
              {{ v[0] }} · {{ k }}
            </option>
          </select></label
        >
        <label
          >生效条件<select v-model="filter">
            <option value="">全部成功流水</option>
            <optgroup label="按渠道">
              <option>线上</option>
              <option>线下</option>
            </optgroup>
            <optgroup label="按区域">
              <option v-for="region in cat.regions" :key="region">
                {{ region }}
              </option>
            </optgroup>
          </select></label
        >
        <div>
          <b>金额字段</b>
          <p>cents · 分</p>
          <small>按已对账的字段映射读取</small>
        </div>
      </div>
    </fieldset>
    <aside>
      <h2>提交前验证</h2>
      <small>使用已发布批次 · {{ cat.active?.batch }}</small>
      <TermDiff :before="trial?.previous?.rule || current?.rule" :rule="body" />
      <div v-if="!mayTry" class="tm-warning">
        可保存草稿。试算需口径预览和查询权限。
      </div>
      <button v-else type="submit" :disabled="busy || !complete">
        <Calculator :size="16" />试算并检查重名
      </button>
      <p v-if="!complete">请先补全定义、责任人和正反例。</p>
      <div v-if="trial" class="tm-trial">
        <div class="tm-warning" v-if="trial.conflicts.length">
          <b><TriangleAlert :size="15" /> 存在同名或同义词</b>
          <div v-for="name of trial.conflicts" :key="name">{{ name }}</div>
          用户提问时需选择业务域。
        </div>
        <small>本期合计 · 来源列 {{ trial.origin.column }}</small>
        <h2>{{ money(trial.total.current, trial.unit) }}</h2>
        <div v-for="r of trial.rows" :key="r.label" class="title">
          <small>{{ r.label }}</small
          >{{ money(r.current, trial.unit) }}
        </div>
      </div>
      <div class="tm-actions">
        <button
          type="button"
          :disabled="busy || !ready"
          @click="run(() => persist(false), '草稿已保存，仅自己可见')"
        >
          保存草稿
        </button>
        <button
          type="button"
          class="primary"
          :disabled="busy || !trial"
          @click="
            run(() => persist(true), '已交给其他复核人，发布后才会用于问数')
          "
        >
          <Send :size="15" />提交复核
        </button>
      </div>
    </aside>
  </form>
</template>
