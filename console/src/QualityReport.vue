<script setup lang="ts">
import { CheckCircle2, TriangleAlert } from "lucide-vue-next";
import { ruleText, type Quality, type QualityReport } from "./quality";
defineProps<{
  report?: QualityReport | null;
  before?: Quality | null;
  after?: Quality | null;
  changed: boolean;
}>();
const reviewed = defineModel<boolean>();
const names = {
  unique: "业务唯一键",
  required: "必填字段",
  window: "日期范围",
};
</script>
<template>
  <div class="quality-result" v-if="report || changed">
    <template v-if="report">
      <div class="heading">
        <h3>
          <CheckCircle2 v-if="report.passed" :size="17" /><TriangleAlert
            v-else
            :size="17"
          />发布质量检查
        </h3>
        <b :class="{ fail: !report.passed }">{{
          report.passed ? "全部通过" : "暂不可发布"
        }}</b>
      </div>
      <p>检查发布后的全部 {{ report.rows }} 行。不同规则可能命中同一行。</p>
      <div
        class="check-line"
        v-for="(item, index) in report.items"
        :key="index"
      >
        <small>{{ names[item.kind] }}</small>
        <span
          >{{ item.fields.join(" + ")
          }}<small v-if="item.kind === 'window' && after?.window"
            >{{ after.window.from }} 至 {{ after.window.through }}</small
          ></span
        >
        <div class="issues">
          <b v-if="item.missing" class="fail">缺失 {{ item.missing }} 行</b>
          <b v-if="item.duplicates" class="fail"
            >重复 {{ item.duplicates }} 行</b
          >
          <b v-if="item.outside" class="fail">越界 {{ item.outside }} 行</b>
          <b v-if="!(item.missing || item.duplicates || item.outside)">通过</b>
        </div>
      </div>
      <p v-if="!report.passed" class="fail">
        请返回检查字段、日期范围或来源数据，修正后重新预览。已发布版本保持不变。
      </p>
    </template>
    <div class="review" v-if="changed">
      <h3>发布质量规则有变更</h3>
      <p>上版 · {{ ruleText(before) }}</p>
      <p>本次 · {{ ruleText(after) }}</p>
      <label
        ><input
          type="checkbox"
          v-model="reviewed"
          aria-label="确认质量规则变更"
        />已核对变更，按本次规则发布</label
      >
    </div>
  </div>
</template>
<style scoped>
.quality-result {
  padding: 16px;
  border: 1px solid var(--edge);
  border-radius: 10px;
  margin: 0 0 20px;
}
.heading,
.check-line,
.issues,
.review label {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 14px;
}
.heading {
  justify-content: space-between;
}
.quality-result b {
  color: var(--green);
  font-weight: 600;
}
.quality-result .fail {
  color: #b42318;
}
.quality-result p {
  font-size: 13px;
  line-height: 1.65;
  margin: 8px 0;
}
.check-line {
  border-top: 1px solid var(--edge);
  padding: 11px 0;
}
.check-line > small {
  width: 95px;
}
.check-line span small {
  display: block;
}
.issues {
  margin-left: auto;
}
.review {
  background: var(--bg);
  padding: 12px;
  border-radius: 8px;
}
.review label,
.review input {
  margin: 0;
}
@media (max-width: 600px) {
  .quality-result {
    padding: 12px;
  }
  .check-line {
    display: grid;
    grid-template-columns: auto 1fr;
  }
  .check-line > small {
    width: auto;
  }
  .issues {
    grid-column: 1/-1;
    margin: 0;
  }
}
</style>
