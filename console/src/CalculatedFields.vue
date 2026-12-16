<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { computed, nextTick, ref, watch } from "vue";
import {
  Plus,
  Trash2,
  Calculator,
  Play,
  Braces,
  Check,
  Search,
} from "lucide-vue-next";
import {
  functions,
  spliceFormula,
  references,
  trialRows,
  type Calculation,
} from "./calculations";
import { operations, type Field, type Summary } from "./datasets";
const confirmAction = useConfirmation();
const props = defineProps<{
  fields: Field[];
  summary?: Summary;
  failure: string;
  invalid: string;
}>();
const rows = defineModel<Calculation[]>({ required: true });
defineEmits<{ test: [] }>();
const index = ref(0),
  search = ref(""),
  box = ref<HTMLTextAreaElement>(),
  nameInput = ref<HTMLInputElement>(),
  tip = ref("");
const item = computed(() => rows.value[index.value]);
const inputs = computed(() =>
  [...props.fields, ...rows.value.slice(0, index.value)].filter((f) =>
    f.label.toLowerCase().includes(search.value.trim().toLowerCase()),
  ),
);
const outputs = computed(() =>
  props.summary ? trialRows(props.fields, rows.value, props.summary) : [],
);
const dependents = computed(() =>
  rows.value
    .slice(index.value + 1)
    .filter((c) => item.value?.label && references(c.formula, item.value.label))
    .map((c) => c.label),
);
function select(i: number) {
  index.value = i;
  tip.value = "";
  search.value = "";
}
async function add() {
  rows.value.push({
    label: "",
    role: "number",
    op: "sum",
    formula: "",
    description: "",
  });
  select(rows.value.length - 1);
  await nextTick();
  nameInput.value?.focus();
}
async function remove() {
  if (
    dependents.value.length ||
    !(await confirmAction(
      "删除计算字段",
      "此字段将从当前配置中移除，发布后生效。",
      "删除字段",
      "danger",
    ))
  )
    return;
  rows.value.splice(index.value, 1);
  select(Math.max(0, index.value - 1));
}
async function insert(token: string, fn = false) {
  const editor = box.value;
  if (!editor || !item.value) return;
  const { formula, cursor } = spliceFormula(
    item.value.formula,
    editor.selectionStart,
    editor.selectionEnd,
    token,
    fn,
  );
  if (formula.length > 500) {
    tip.value = "表达式最多 500 个字符";
    return;
  }
  item.value.formula = formula;
  await nextTick();
  editor.focus();
  editor.setSelectionRange(cursor, cursor);
}
watch(
  () => props.failure,
  async (message) => {
    if (!message) return;
    const parts = message.match(/计算字段「([^」]+)」(?:第 (\d+) 个字符)?/);
    if (!parts) return;
    const i = rows.value.findIndex((f) => f.label === parts[1]);
    if (i < 0) return;
    select(i);
    await nextTick();
    const start = Number(parts[2] || 1) - 1;
    box.value?.focus();
    box.value?.setSelectionRange(start, start + 1);
  },
  { immediate: true },
);
</script>
<template>
  <section class="fx">
    <div class="dsbar">
      <h2>
        <Calculator :size="18" />计算字段 <small>{{ rows.length }} / 12</small>
      </h2>
      <button
        :disabled="
          rows.length >= 12 ||
          fields.length + rows.length >= 24 ||
          !fields.length
        "
        @click="add"
      >
        <Plus :size="15" />新建计算字段
      </button>
    </div>
    <div v-if="!item" class="nothing">
      <Braces :size="32" />
      <h3>先逐行计算，再按维度汇总</h3>
      <p v-if="!fields.length">请在「来源字段」启用需要参与计算的列。</p>
      <p v-else>
        例如，数量是数值，单价是带「元」的文本，可用下方表达式计算每行金额。
      </p>
      <code v-if="fields.length"
        >ROUND([数量] * NUMBER(REPLACE([单价], '元', '')), 2)</code
      >
    </div>
    <template v-else>
      <div class="layout">
        <div class="outline">
          <b>按顺序计算</b>
          <button
            v-for="(c, i) in rows"
            :key="i"
            @click="select(i)"
            :aria-label="'编辑计算字段' + (i + 1)"
            :aria-pressed="index === i"
          >
            <span>{{ i + 1 }}</span
            ><span
              >{{ c.label || "未命名字段"
              }}<small>{{
                c.role === "number"
                  ? "度量 · " + operations[c.op]
                  : "维度 · 文本"
              }}</small></span
            ><Check v-if="summary" :size="15" />
          </button>
          <p>后面的公式可以引用前面的结果。</p>
        </div>
        <div class="edit">
          <div class="config">
            <label
              >字段名称<input
                ref="nameInput"
                aria-label="计算字段名称"
                maxlength="32"
                v-model="item.label"
                placeholder="例如，库存金额"
            /></label>
            <label
              >输出类型<select aria-label="计算结果类型" v-model="item.role">
                <option value="number">数值度量</option>
                <option value="text">文本维度</option>
              </select></label
            >
            <label v-if="item.role === 'number'"
              >默认汇总<select aria-label="计算字段汇总" v-model="item.op">
                <option v-for="(name, id) in operations" :value="id" :key="id">
                  {{ name }}
                </option>
              </select></label
            >
          </div>
          <div class="dsbar">
            <b>表达式</b><small>{{ item.formula.length }} / 500</small>
          </div>
          <div
            class="expression"
            :class="{ failed: failure.includes('「' + item.label + '」') }"
          >
            <div class="operators">
              <button
                v-for="op in [
                  '+',
                  '-',
                  '*',
                  '/',
                  '(',
                  ')',
                  '=',
                  '!=',
                  '>',
                  '>=',
                  '<',
                  '<=',
                  ',',
                ]"
                :key="op"
                @click="insert(op)"
              >
                {{ op }}
              </button>
            </div>
            <textarea
              ref="box"
              v-model="item.formula"
              rows="4"
              aria-label="计算表达式"
              spellcheck="false"
              maxlength="500"
              placeholder="从列表点选字段，或输入 [字段名称]"
            ></textarea>
          </div>
          <p class="warning" v-if="failure">{{ failure }}</p>
          <p v-else>
            空值默认保留。金额用 ROUND 指定精度，除法可用 IF
            处理分母为零的情况。
          </p>
          <label
            >说明（选填）<input
              v-model="item.description"
              maxlength="160"
              aria-label="计算字段说明"
              placeholder="记录口径、单位或空值处理方式"
          /></label>
          <div class="dsbar">
            <button
              :disabled="!!dependents.length"
              @click="remove"
              class="link"
            >
              <Trash2 :size="15" />删除字段
            </button>
            <button
              class="primary"
              :disabled="!!invalid"
              @click="$emit('test')"
            >
              <Play :size="15" />试算全部
            </button>
          </div>
          <small v-if="dependents.length"
            >被
            {{ dependents.join("、") }}
            引用，请先修改下游公式再删除或改名。</small
          >
        </div>
        <div class="library">
          <b>插入字段</b>
          <label class="find"
            ><Search :size="15" /><input
              type="search"
              v-model="search"
              aria-label="查找公式字段"
              placeholder="搜索可用字段"
          /></label>
          <div class="refs">
            <button
              v-for="(field, i) in inputs"
              :key="i"
              @click="insert('[' + field.label + ']')"
              :aria-label="'引用' + field.label"
            >
              {{ field.label
              }}<small>{{ field.role === "number" ? "数值" : "文本" }}</small>
            </button>
            <p v-if="!inputs.length">没有可用字段</p>
          </div>
          <b>内置函数</b>
          <div class="functions">
            <button
              v-for="[fn, template, help] in functions"
              :key="fn"
              :title="help"
              @mouseenter="tip = help"
              @focus="tip = help"
              @click="insert(template, true)"
            >
              {{ fn }}
            </button>
          </div>
          <p>{{ tip || "可选中表达式中的一段，再点函数将其包裹。" }}</p>
        </div>
      </div>
      <div v-if="summary" class="out" role="status">
        <h3>试算通过 · {{ summary.rows }} 行</h3>
        <div v-for="row in outputs" :key="row.label" class="quality-line">
          <b>{{ row.label }}</b
          ><span>空值 {{ row.blanks }}</span>
          <template v-if="row.total"
            ><span>最小 {{ row.total.min ?? "—" }}</span
            ><span>最大 {{ row.total.max ?? "—" }}</span
            ><b>合计 {{ row.total.count ? row.total.sum : "—" }}</b></template
          ><span v-else>有效 {{ summary.rows - row.blanks }} 行</span>
        </div>
      </div>
    </template>
  </section>
</template>
<style scoped>
.layout {
  display: grid;
  grid-template-columns: minmax(165px, 19%) minmax(0, 1fr) minmax(220px, 24%);
  gap: 20px;
  align-items: start;
}
.outline,
.library {
  background: var(--bg);
  border: 1px solid var(--edge);
  border-radius: 10px;
  padding: 14px;
  min-width: 0;
}
.outline button {
  width: 100%;
  display: grid;
  grid-template-columns: auto 1fr auto;
  align-items: start;
  text-align: left;
  margin: 9px 0;
  overflow-wrap: anywhere;
}
.outline button span:first-child {
  color: var(--green);
  font-variant-numeric: tabular-nums;
}
.outline button small {
  display: block;
  margin-top: 4px;
  font-size: 12px;
  font-weight: 400;
}
.outline button[aria-pressed="true"] {
  border-color: var(--green);
  color: var(--green);
  background: var(--tint);
}
.fx p {
  font-size: 13px;
  margin: 10px 0;
}
.fx .find {
  margin: 8px 0;
}
.refs {
  max-height: 163px;
  overflow: auto;
  margin-bottom: 16px;
}
.refs button {
  justify-content: space-between;
  text-align: left;
  width: 100%;
  background: transparent;
  padding: 5px 6px;
  border: 0;
}
.refs button small {
  white-space: nowrap;
  font-size: 12px;
}
.refs button:hover {
  background: var(--tint);
}
.config {
  display: grid;
  grid-template-columns: 1.3fr 1fr 0.85fr;
  gap: 10px;
}
.functions,
.operators {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  padding: 10px 0;
}
.operators {
  padding: 8px;
  background: var(--bg);
  border-bottom: 1px solid var(--edge);
}
.functions button,
.operators button {
  font:
    13px/1.5 Consolas,
    monospace;
  padding: 3px 8px;
  border-radius: 5px;
}
.operators button {
  min-width: 27px;
}
.expression {
  border: 1px solid var(--edge);
  border-radius: 8px;
  overflow: hidden;
}
.expression:focus-within {
  border-color: var(--green);
  box-shadow: 0 0 0 2px var(--tint);
}
.expression.failed {
  border-color: #c5471a;
}
textarea {
  font:
    15px/1.85 Consolas,
    monospace;
  width: 100%;
  padding: 16px;
  resize: vertical;
  display: block;
  outline: 0;
  border: 0;
  min-height: 130px;
  color: var(--ink);
  background: var(--panel);
}
.fx .edit .dsbar {
  margin-bottom: 8px;
}
.out {
  margin-top: 20px;
  border-top: 1px solid var(--edge);
  padding: 18px 0 0;
}
.out h3 {
  color: var(--green);
}
@media (max-width: 1180px) {
  .layout {
    grid-template-columns: minmax(165px, 25%) minmax(0, 1fr);
  }
  .library {
    grid-column: 1/-1;
  }
  .refs {
    display: flex;
    flex-wrap: wrap;
    gap: 5px;
  }
  .refs button {
    width: auto;
    background: var(--panel);
  }
}
@media (max-width: 810px) {
  .layout,
  .config {
    grid-template-columns: minmax(0, 1fr);
  }
  .layout {
    gap: 12px;
  }
  .config {
    gap: 0;
  }
  .outline {
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
    align-items: center;
  }
  .outline button {
    width: auto;
    margin: 0;
  }
  .outline p {
    display: none;
  }
}
</style>
