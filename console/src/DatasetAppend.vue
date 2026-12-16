<script setup lang="ts">
import { computed, ref } from "vue";
import {
  FilePlus2,
  Replace,
  History,
  ScanLine,
  Database,
} from "lucide-vue-next";
import { api, run, error } from "./api";
import { time, type Column, type Source } from "./sources/model";
import LocalFile from "./sources/LocalFile.vue";
import type { Head } from "./datasets";
import {
  inputs,
  importName,
  axes,
  blocker,
  type Rule,
  type Entry,
  type Action,
  type Uploads,
} from "./append";
const props = defineProps<{
  prior: Head;
  sources: Source[];
  stage: number;
  active: boolean;
  target?: Entry;
  permitted: boolean;
}>();
defineEmits<{
  review: [action: Action];
  switch: [active: boolean, target?: Entry];
}>();
const uploads = defineModel<Uploads>("uploads", { required: true });
const rule = defineModel<Rule>("rule", { required: true });
const history = ref<Entry[]>();
const parts = computed(() => inputs(props.prior.spec, props.sources));
const reason = computed(
  () =>
    blocker(props.prior, props.sources) ||
    (!props.permitted ? "当前账号没有完整预览和问数权限。" : ""),
);
function toggle() {
  if (history.value) {
    history.value = undefined;
    return;
  }
  void run(async () => {
    history.value = await api<Entry[]>("datasets/validate?imports=true", {
      id: props.prior.id,
      version: props.prior.version,
    });
  });
}
async function load(i: number, file: string, name: string) {
  const part = parts.value[i];
  delete uploads.value[part.id];
  if (!file) return;
  const fields = await api<Column[]>("sources/metadata?withTypes=true", {
    ref: "csv",
    file,
  });
  const missing = part.columns.filter((c) => !fields.some((f) => f.name === c));
  if (missing.length)
    throw Error(
      part.label + "缺少原列 " + missing.join("、") + "，请补齐后重传",
    );
  uploads.value[part.id] = { file, name };
}
</script>
<template>
  <section v-if="stage === 1" class="file-mode">
    <div class="dsbar">
      <h2>
        {{ prior.spec.name
        }}<small
          >v{{ prior.version }} ·
          {{ prior.summary.rows.toLocaleString() }} 行</small
        >
      </h2>
      <button
        class="link"
        type="button"
        :aria-expanded="!!history"
        @click="toggle"
      >
        <History :size="16" />更新记录
      </button>
    </div>
    <div v-if="history" class="imports">
      <small>最近 20 次发布与撤回</small>
      <div v-for="v in history" :key="v.version">
        <b>v{{ v.version }}</b>
        <strong>{{ importName(v) }}</strong>
        <span>{{ v.active ? "合计 " + v.rows + " 行" : "暂停使用" }}</span>
        <small v-if="v.receipt"
          >{{ v.receipt.rule.mode === "unique" ? "逐行唯一" : "整批防重" }} ·
          {{ v.receipt.rule.keys.join(" + ") }} ·
          {{ v.receipt.partitions }} 组</small
        >
        <small class="when">{{ time(v.time) }}</small>
        <small v-if="v.replacedBy">已由 v{{ v.replacedBy }} 更正</small>
        <small v-else-if="v.removedBy">已由 v{{ v.removedBy }} 移除</small>
        <small v-else-if="v.restoredBy">已由 v{{ v.restoredBy }} 恢复</small>
        <button
          v-else-if="v.restorable"
          type="button"
          :disabled="!!reason"
          @click="$emit('review', { kind: 'restore', version: v.version })"
        >
          预览恢复
        </button>
        <template v-else-if="v.editable"
          ><button
            type="button"
            :disabled="!!reason || target?.version === v.version"
            @click="$emit('switch', true, v)"
          >
            {{ target?.version === v.version ? "正在更正" : "更正本批" }}
          </button>
          <button
            type="button"
            :disabled="!!reason"
            @click="$emit('review', { kind: 'remove', version: v.version })"
          >
            预览移除
          </button></template
        >
        <small v-else-if="v.receipt">不在当前更新范围内</small>
      </div>
    </div>
    <div v-if="target?.receipt" class="change-note">
      <div class="dsbar">
        <h3>更正 v{{ target.version }} · 原批 {{ target.receipt.rows }} 行</h3>
        <button type="button" class="link" @click="$emit('switch', false)">
          取消更正
        </button>
      </div>
      仅替换这批数据，保留其余
      {{ prior.summary.rows - target.receipt.rows }}
      行。请上传同一批的完整文件，防重维度「{{
        target.receipt.rule.keys.join(" + ")
      }}」的取值范围须与原批相同。
    </div>
    <div v-else class="options" aria-label="文件更新方式">
      <button
        type="button"
        :aria-pressed="!active"
        @click="active && $emit('switch', false)"
      >
        <Replace :size="19" /><span
          >整份替换<small>上传完整数据，重新配置字段与关联。</small></span
        >
      </button>
      <button
        type="button"
        :aria-pressed="active"
        :disabled="!!reason"
        @click="!active && $emit('switch', true)"
      >
        <FilePlus2 :size="19" /><span
          >追加文件<small>保留上版数据，只上传新增明细。</small></span
        >
      </button>
    </div>
    <p v-if="reason">{{ reason }}</p>
    <small v-else-if="!target"
      >切换方式将清空本次未发布的配置和文件。在更新记录中可更正、移除或恢复单批数据。</small
    >
    <template v-if="active">
      <p v-if="!target">
        沿用上版字段、公式、关联与读者。仅对本批记录查找档案，旧记录保留原值。累计余额或跨批调整请选择整份替换。
      </p>
      <div v-for="(part, i) in parts" :key="part.id" class="part">
        <h3>
          <Database :size="16" />{{ part.label }} · {{ part.name
          }}<small>{{
            part.file
              ? i
                ? "完整档案"
                : target
                  ? "更正明细"
                  : "新增明细"
              : "按当前连接读取"
          }}</small>
        </h3>
        <div class="cols">
          <small>需要的列</small
          ><code v-for="c in part.columns" :key="c">{{ c }}</code>
        </div>
        <LocalFile
          v-if="part.file"
          :label="
            i
              ? part.label + '档案文件'
              : target
                ? '更正主表文件'
                : '追加主表文件'
          "
          :current="uploads[part.id]?.name"
          :receive="(file, name) => load(i, file, name)"
        />
        <small v-if="uploads[part.id]" class="live"
          >已匹配全部必需列 · {{ uploads[part.id].name }}</small
        >
      </div>
    </template>
  </section>
  <section v-else-if="target?.receipt && stage === 2" class="file-mode">
    <div class="dsbar">
      <h2><ScanLine :size="18" />核对原批范围</h2>
      <small>更正 v{{ target.version }} · 当前 v{{ prior.version }}</small>
    </div>
    <div class="imports">
      <div>
        <b>原批发布</b>{{ time(target.time) }} · {{ target.receipt.rows }} 行
      </div>
      <div><b>更正文件</b>{{ uploads[prior.spec.main.source]?.name }}</div>
      <div>
        <b>沿用规则</b>{{ rule.mode === "unique" ? "逐行唯一" : "整批防重" }} ·
        {{ rule.keys.join(" + ") }} · {{ target.receipt.partitions }} 组
      </div>
    </div>
    <p>
      系统将逐组匹配原批范围，检查是否缺少或多出防重组合。其他批次的分组和关联结果保持原样。
    </p>
    <p class="note">如要更改防重维度的取值，请返回并使用整份替换。</p>
  </section>
  <section v-else-if="active && stage === 2" class="file-mode">
    <div class="dsbar">
      <h2><ScanLine :size="18" />检查重复数据</h2>
      <small
        >上版 {{ prior.summary.rows }} 行 ·
        {{ uploads[prior.spec.main.source]?.name }}</small
      >
    </div>
    <div class="options">
      <button
        v-for="m in ['partition', 'unique'] as const"
        :key="m"
        type="button"
        :aria-pressed="rule.mode === m"
        @click="
          rule.mode = m;
          error = '';
        "
      >
        <span
          >{{ m === "partition" ? "整批防重" : "逐行唯一"
          }}<small>{{
            m === "partition"
              ? "适合同日多笔流水。批内可重复，不可与历史重叠。"
              : "适合唯一订单号。上版和本批各自也不可重复。"
          }}</small></span
        >
      </button>
    </div>
    <h3>
      防重维度 <small>已选 {{ rule.keys.length }} / 4</small>
    </h3>
    <p>
      选择能够区分两批数据的主表维度。多选时按组合判断，存在空值或重复会停止追加。
    </p>
    <div class="keys">
      <label v-for="f in axes(prior.spec)" :key="f.label"
        ><input
          type="checkbox"
          v-model="rule.keys"
          :value="f.label"
          :aria-label="f.label"
          :disabled="rule.keys.length >= 4 && !rule.keys.includes(f.label)"
          @change="error = ''"
        />{{ f.label }}<small>{{ f.column }}</small></label
      >
    </div>
    <p class="note">
      {{
        rule.keys.length
          ? "按「" + rule.keys.join(" + ") + "」核对整批文件。"
          : "例如，每天上传所有门店流水可选日期，分店补交时可同时选日期和门店。"
      }}
    </p>
  </section>
</template>
<style scoped>
.file-mode {
  margin-bottom: 16px;
}
.options {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  margin: 10px 0;
}
.options button {
  justify-content: flex-start;
  text-align: left;
  padding: 16px;
  gap: 12px;
  white-space: normal;
  line-height: 1.55;
  font-weight: 600;
}
.options small {
  display: block;
  font-weight: 400;
  margin-top: 4px;
}
.options button[aria-pressed="true"],
.keys label:has(input:checked) {
  color: var(--green);
  border-color: var(--green);
  background: #f4f7ff;
}
.file-mode .options svg {
  flex: none;
}
.imports {
  padding: 12px 16px;
  background: #f6f8fc;
  max-height: min(54vh, 510px);
  overflow: auto;
  margin-bottom: 16px;
}
.imports div,
.keys,
.cols,
.keys label {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.imports div {
  border-top: 1px solid #dee5f1;
  padding: 10px 0;
  margin-top: 6px;
}
.change-note {
  padding: 16px;
  background: var(--tint);
  border-left: 3px solid var(--green);
  line-height: 1.7;
}
.change-note .dsbar:not(:last-child) {
  margin: 0 0 6px;
}
.imports div .when {
  margin-left: auto;
}
.part,
.file-mode .options + h3 {
  border-top: 1px solid #dee5f1;
  padding-top: 20px;
  margin-top: 20px;
}
.cols {
  gap: 6px;
  margin: 10px 0;
}
.cols code,
.note {
  background: #f3f6fc;
  padding: 3px 8px;
  border-radius: 5px;
}
.part > .live {
  display: block;
  margin-top: 10px;
}
.keys label {
  border: 1px solid #dce3f2;
  padding: 12px 15px;
  border-radius: 8px;
  cursor: pointer;
  margin: 0;
  gap: 7px;
}
.keys input {
  width: 16px;
  height: 16px;
  accent-color: var(--green);
  margin: 0;
}
.note {
  padding: 12px 14px;
  margin-bottom: 0;
}
@media (max-width: 700px) {
  .options {
    grid-template-columns: minmax(0, 1fr);
  }
  .options button {
    padding: 12px;
  }
  .keys {
    gap: 6px;
  }
}
</style>
