<script setup lang="ts">
import { computed, ref } from "vue";
import {
  Pencil,
  ArrowRight,
  ChevronRight,
  Database,
  MessagesSquare,
  GitBranch,
  RotateCcw,
} from "lucide-vue-next";
import { api, run, busy, allowed, type Catalog } from "../api";
import type { Result } from "../result";
import { money } from "../format";
import { type Book, type Entry, date, impact } from "./book";
import TermDiff from "./TermDiff.vue";
const props = defineProps<{
  cat: Catalog;
  book: Book;
  item: Entry;
  editor: boolean;
  saved: (stage: string, id: string) => Promise<void>;
}>();
const emit = defineEmits<{ edit: [copy: boolean] }>();
const v = props.item,
  r = v.rule;
const previous = props.book.active.find((e) => e.rule.key === r.key);
const base = v.state === "基础口径",
  draft = v.state === "草稿",
  pending = v.state === "待复核";
const disabled = props.book.disabled?.includes(v.id);
const isLive = base || previous?.id === v.id;
const blocked = props.book.blocked.includes(v.id);
const may = (permission: string) =>
  allowed(props.cat, "definition:" + permission);
const actions = ref(false);
const affected = computed(() => impact(props.book.versions, r));
const answer = ref<Result>(),
  question = ref(r.example || r.name);
const conflicts = computed(() =>
  props.book.active.filter(
    (x) =>
      x.rule.key !== r.key &&
      [x.rule.name, ...x.rule.aliases].some((word) =>
        [r.name, ...r.aliases].includes(word),
      ),
  ),
);
async function ask(text: string) {
  answer.value = undefined;
  answer.value = await api<Result>("ask", { text, mode: "rule" });
}
async function change(path: string, payload: unknown, stage: string) {
  const result = await api<Entry>("definitions" + path, payload);
  await props.saved(stage, result.id || v.id);
}
</script>
<template>
  <article class="tm-sheet">
    <div class="title">
      <small
        >{{ r.domain || "未分配业务域" }} <ChevronRight :size="14" />
        {{ r.objectName }}</small
      >
      <button
        v-if="editor && !pending"
        :disabled="busy"
        @click="emit('edit', base)"
      >
        <Pencil :size="14" />{{
          base ? "基于此新建" : draft ? "继续编辑" : "编辑新版本"
        }}
      </button>
    </div>
    <h2>
      {{ r.name }}
      <small>{{ r.key }} {{ v.version ? "· v" + v.version : "" }}</small>
    </h2>
    <div class="tm-labels">
      <span>{{ blocked ? "绑定不可用" : v.state }}</span
      ><small>责任人　{{ r.owner || "待填写" }}</small>
    </div>
    <div class="tm-warning" v-if="conflicts.length">
      同名或同义词也用于
      {{
        conflicts.map((e) => e.rule.domain + " · " + e.rule.name).join("、")
      }}。命中多个口径时需要选择。
    </div>
    <div class="tm-definition">{{ r.description || "尚未填写定义" }}</div>
    <dl>
      <dt>同义词</dt>
      <dd>{{ r.aliases.join("、") || "无" }}</dd>
      <dt>计算依据</dt>
      <dd>
        {{
          v.dependencies?.[0]?.rule?.name || cat.metrics[r.left]?.[0] || r.left
        }}
        {{ v.dependencies?.length ? "· v" + v.dependencies[0].version : "" }} ·
        {{
          r.condition
            ? (r.condition.field === "region" ? "区域" : "渠道") +
              "为" +
              r.condition.value
            : "全部成功流水"
        }}
      </dd>
      <dt>示例问法</dt>
      <dd>{{ r.example || "未填写" }}</dd>
      <dt>不适用</dt>
      <dd>{{ r.counterexample || "未填写" }}</dd>
    </dl>
    <TermDiff v-if="!isLive" :before="previous?.rule" :rule="r" />
    <div class="tm-review" v-if="pending">
      <small v-if="book.mine?.includes(v.id)"
        >你提交的版本需由其他人复核。</small
      >
      <div v-else-if="may('approve')" class="tm-actions">
        <button
          :disabled="busy"
          @click="
            run(
              () => change('/review', { id: v.id, approve: false }, '已退回'),
              '已退回',
            )
          "
        >
          退回
        </button>
        <button
          :disabled="busy || blocked"
          class="primary"
          @click="
            run(
              () => change('/review', { id: v.id, approve: true }, '已发布'),
              '已发布，试问可验证新口径',
            )
          "
        >
          通过并发布
        </button>
      </div>
    </div>
    <div v-if="draft" class="tm-actions">
      <button v-if="!actions" @click="actions = true">删除草稿</button>
      <template v-else
        >确认删除个人草稿？<button @click="actions = false">取消</button
        ><button
          :disabled="busy"
          @click="run(() => change('?action=discard', r, '草稿'), '草稿已删除')"
        >
          确认删除
        </button></template
      >
    </div>
    <div
      v-if="isLive && cat.active && allowed(cat, 'query:run')"
      class="tm-question"
    >
      <h3><MessagesSquare :size="17" /> 试问</h3>
      <form @submit.prevent="run(() => ask(question))">
        <input
          aria-label="验证问法"
          v-model.trim="question"
          maxlength="180"
          required
          @input="answer = undefined"
          :disabled="busy"
        />
        <button :disabled="busy" class="primary">
          验证问法 <ArrowRight :size="15" />
        </button>
      </form>
      <div v-if="answer?.status === 'clarify'" class="tm-result">
        <p>{{ answer.message }}</p>
        <button
          v-for="choice in answer.choices"
          :key="choice"
          :disabled="busy"
          @click="run(() => ask(choice))"
        >
          {{ choice }}
        </button>
      </div>
      <div v-else-if="answer" class="tm-result">
        <b
          >{{ answer.definition[0] }} ·
          {{ money(answer.total.current, answer.unit) }}</b
        >
        <p>
          {{ answer.version }} · {{ answer.batch }} · {{ answer.definition[1] }}
        </p>
      </div>
    </div>
    <details :open="!!v.origin && !draft">
      <summary><GitBranch :size="16" /> 对象与字段来源</summary>
      <dl>
        <dt>事件粒度</dt>
        <dd>一笔成功的收款或退款</dd>
        <dt>联合主键</dt>
        <dd>tenant + event_id</dd>
        <dt>对象关系</dt>
        <dd>一个区域或渠道对应多笔流水</dd>
        <dt>客户关系</dt>
        <dd>一位客户可有多笔流水，缺少 customer_id，暂不能关联。</dd>
        <template v-if="v.origin">
          <dt>送审批次</dt>
          <dd>
            {{ v.origin.batch }} ·
            {{ v.origin.exact ? "批次映射" : "历史连接映射" }}
          </dd>
          <dt>金额来源</dt>
          <dd><Database :size="14" /> {{ v.origin.column }} → cents（分）</dd>
          <dt>内容摘要</dt>
          <dd>
            <code>{{ v.origin.digest }}</code>
          </dd>
        </template>
      </dl>
      <details v-if="v.origin?.columns">
        <summary>查看全部字段映射</summary>
        <dl>
          <template v-for="(value, key) in v.origin.columns" :key="key"
            ><dt>{{ key }}</dt>
            <dd>{{ value }}</dd></template
          >
        </dl>
      </details>
    </details>
    <p v-if="v.submitted">
      <small
        >{{ draft ? "保存" : "提交" }}于 {{ date(v.submitted) }}
        {{ v.reviewed ? " · 复核于 " + date(v.reviewed) : "" }}
        {{ v.restoredFrom ? " · 从历史版本恢复" : "" }}</small
      >
    </p>
    <div class="tm-actions" v-if="book.manager && !draft && !base">
      <button
        v-if="editor && may('restore') && !isLive && v.state === '已发布'"
        :disabled="busy || blocked"
        @click="
          run(
            () => change('/restore', { id: v.id }, '待复核'),
            '已提交恢复申请',
          )
        "
      >
        <RotateCcw :size="14" />恢复并送审
      </button>
      <button v-if="may('field') && !actions" @click="actions = true">
        {{ disabled ? "重新启用字段" : "查看停用影响" }}
      </button>
    </div>
    <div class="tm-warning" v-if="actions && !draft">
      <b
        >{{ disabled ? "重新启用" : "停用" }} {{ r.domain }} /
        {{ r.objectName }} / cents</b
      >
      <p>涉及当前与历史版本，停用后相关口径不再用于新查询。</p>
      <div v-for="a in affected" :key="a.key">
        {{ a.type }}引用 · {{ a.key }}
      </div>
      <div class="tm-actions">
        <button @click="actions = false">取消</button>
        <button
          :disabled="busy"
          @click="
            run(
              () =>
                change(
                  '/field',
                  { id: v.id, enabled: !!disabled },
                  disabled ? '已发布' : '绑定停用',
                ),
              disabled ? '已启用字段' : '已停用字段',
            )
          "
        >
          确认{{ disabled ? "启用" : "停用" }}
        </button>
      </div>
    </div>
  </article>
</template>
