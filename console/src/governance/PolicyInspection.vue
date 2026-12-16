<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ArrowLeft,
  ArrowUpRight,
  CircleCheck,
  CircleAlert,
  ScanSearch,
} from "lucide-vue-next";
import { api, busy, run } from "../api";
import {
  facts,
  label,
  names,
  state,
  type Policy,
  type PolicyDirectory,
} from "./policy";
import type { Subject } from "./scopes";
import SubjectSelect from "./SubjectSelect.vue";

interface Inspection {
  subject: Subject;
  personal: Policy | null;
  organization: Policy | null;
  effective: Policy | null;
  reason: string;
  restrictions: string[];
  checkedAt: string;
}
const props = defineProps<{ directory: PolicyDirectory; regions: string[] }>();
defineEmits<{ back: [subject?: string] }>();
const kind = ref(props.directory.people ? "user" : "org");
const subject = ref(kind.value + "-");
const region = ref("");
const metric = ref("");
const channel = ref(false);
const report = ref<Inspection>();
const selected = computed(() => !subject.value.endsWith("-"));
const person = computed(() => kind.value === "user");
const blocked = computed(() => !!report.value?.restrictions.length);
const columns = computed(() => {
  const r = report.value;
  if (!r) return [];
  const sources = person.value
    ? [
        { title: "个人策略", policy: r.personal },
        { title: "主组织策略", policy: r.organization },
      ]
    : [];
  return [
    ...sources,
    {
      title: person.value ? "生效范围" : "组织策略",
      policy: person.value ? r.effective : r.organization,
    },
  ].map((c) => ({
    ...c,
    values: c.policy
      ? {
          ...facts(c.policy),
          访问状态: state(c.policy, Date.parse(r.checkedAt)),
        }
      : null,
  }));
});
watch(kind, () => {
  subject.value = kind.value + "-";
  region.value = "";
  metric.value = "";
  channel.value = false;
  report.value = undefined;
});
watch([region, metric, channel], () => (report.value = undefined));
watch(subject, () => {
  report.value = undefined;
  if (selected.value) inspect();
});
function inspect() {
  void run(async () => {
    report.value = undefined;
    report.value = await api<Inspection>("policies?action=inspect", {
      subject: subject.value,
      region: region.value || null,
      metric: metric.value || null,
      channel: channel.value,
    });
  });
}
</script>
<template>
  <button class="link" :disabled="busy" @click="$emit('back')">
    <ArrowLeft :size="15" />授权列表
  </button>
  <div class="title">
    <div>
      <h1>权限排查</h1>
      <p>核对销售流水的数据范围。不会执行查询或更改授权。</p>
    </div>
  </div>
  <div class="inspector">
    <fieldset :disabled="busy">
      <h2>核对对象</h2>
      <label
        >对象类型<select v-model="kind">
          <option v-if="directory.people" value="user">个人</option>
          <option v-if="directory.organizations" value="org">组织</option>
        </select></label
      >
      <SubjectSelect
        :key="kind"
        v-model="subject"
        :kind="kind"
        :locked="false"
        :directory="true"
        url="policies?workspace=true"
        :existing="[]"
        :confirmed="report?.subject"
        inspect
      />
      <h3>要查询的内容</h3>
      <label
        >销售区域<select v-model="region">
          <option value="">不限区域</option>
          <option v-for="area in regions" :key="area">{{ area }}</option>
        </select></label
      >
      <label
        >基础指标<select v-model="metric">
          <option value="">不限指标</option>
          <option v-for="(name, key) in names" :key="key" :value="key">
            {{ name }}
          </option>
        </select></label
      >
      <label class="inline"
        ><input v-model="channel" type="checkbox" />按渠道筛选或分组</label
      >
      <button class="primary" :disabled="!selected" @click="inspect">
        <ScanSearch :size="16" />核验权限
      </button>
    </fieldset>
    <section aria-live="polite" :aria-busy="busy">
      <div v-if="!report" class="blank">
        <ScanSearch :size="34" />
        <b>{{
          busy
            ? "正在核验…"
            : selected
              ? "点击核验权限，重新读取最新策略"
              : person
                ? "选择人员，查看实际生效范围"
                : "选择组织，查看已配置的范围"
        }}</b>
        <span v-if="person">没有个人策略的员工也可能从主组织获得权限。</span>
      </div>
      <template v-else>
        <div class="conclusion" :class="{ blocked }">
          <component :is="blocked ? CircleAlert : CircleCheck" :size="21" />
          <div>
            <h2>{{ blocked ? "数据范围受限" : "数据范围通过" }}</h2>
            <div class="scope-summary">
              {{ region || "不限区域" }} ·
              {{ metric ? names[metric] : "不限指标" }} ·
              {{ channel ? "按渠道筛选或分组" : "不使用渠道" }}
            </div>
            <span
              >{{ report.reason }} ·
              {{
                new Date(report.checkedAt).toLocaleString("zh-CN", {
                  hour12: false,
                })
              }}
              核验</span
            >
            <ul v-if="blocked">
              <li v-for="reason in report.restrictions" :key="reason">
                {{
                  metric
                    ? reason.replace(
                        "所选基础指标",
                        "「" + names[metric] + "」",
                      )
                    : reason
                }}
              </li>
            </ul>
          </div>
        </div>
        <p v-if="!person">
          仅核对本组织。成员另有个人策略时还需取交集，下级组织不继承此范围。
        </p>
        <p v-else-if="report.subject.primary">
          主组织 · {{ report.subject.organization }}
          {{ label(report.subject.primary) }}
        </p>
        <p v-else>StaffOS 未设置主组织。</p>
        <div class="sources" :class="{ single: !person }">
          <section v-for="c in columns" :key="c.title">
            <h2>{{ c.title }}</h2>
            <dl v-if="c.values">
              <template v-for="(value, key) in c.values" :key="key"
                ><dt>{{ key }}</dt>
                <dd>{{ value }}</dd></template
              >
            </dl>
            <p v-else>{{ c.title === "生效范围" ? "不可访问" : "未配置" }}</p>
            <button
              v-if="c.policy && c.title !== '生效范围'"
              class="link"
              :disabled="busy"
              @click="$emit('back', c.policy.subject)"
            >
              查看{{
                c.title === "个人策略" ? "个人" : "组织"
              }}授权<ArrowUpRight :size="14" />
            </button>
          </section>
        </div>
        <small
          >实际访问还要校验登录状态、产品角色和看板权限。每期分组笔数在查询时检查。</small
        >
      </template>
    </section>
  </div>
</template>
<style scoped>
.inspector {
  display: grid;
  grid-template-columns: minmax(295px, 0.38fr) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
  margin-top: 20px;
}
fieldset,
.inspector > section {
  min-width: 0;
  margin: 0;
  border: 1px solid var(--edge);
  background: var(--panel);
  border-radius: 12px;
  padding: 22px;
}
fieldset :deep(.subject-identity) {
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr);
  gap: 10px;
  align-items: start;
}
fieldset :deep(.subject-identity button) {
  grid-column: 1/-1;
  width: 100%;
  justify-content: center;
}
fieldset :deep(.subject-identity small) {
  margin-top: 4px;
}
.scope-summary {
  margin: 8px 0;
  font-weight: 500;
}
.conclusion + p {
  margin: 16px 0 0;
}
fieldset > .primary {
  width: 100%;
  justify-content: center;
  margin-top: 20px;
}
.blank {
  display: grid;
  gap: 12px;
  min-height: 330px;
  justify-items: center;
  align-content: center;
  text-align: center;
  color: var(--muted);
}
.blank b {
  color: var(--ink);
}
.conclusion {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  background: #e9f7f1;
  color: #12634c;
  padding: 16px;
  border-radius: 8px;
}
.conclusion.blocked {
  color: #834308;
  background: #fff4df;
}
.conclusion h2 {
  margin: 0 0 5px;
  color: inherit;
}
.conclusion span {
  font-size: 13px;
}
ul {
  margin: 8px 0 0;
  padding-left: 18px;
  line-height: 1.75;
}
.sources {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin: 16px 0;
  border: 1px solid var(--edge);
  border-radius: 8px;
  overflow: hidden;
}
.sources.single {
  grid-template-columns: 1fr;
}
.sources section {
  margin: 0;
  border-radius: 0;
  border: 0;
  box-shadow: none;
  padding: 16px;
  min-width: 0;
}
.sources section + section {
  border-left: 1px solid var(--edge);
}
.sources section:last-child {
  background: var(--tint);
}
.sources h2 {
  font-size: 15px;
  margin: 0;
}
.sources dl {
  grid-template-columns: 1fr;
  gap: 3px;
}
.sources dd {
  margin: 0 0 9px;
}
.sources dt {
  font-size: 12px;
}
.sources .link {
  margin-top: 8px;
  padding: 0;
}
@media (max-width: 1150px) {
  .inspector {
    grid-template-columns: minmax(0, 1fr);
  }
  .blank {
    min-height: 120px;
  }
}
@media (max-width: 700px) {
  .inspector > section,
  fieldset {
    padding: 14px;
  }
  .sources {
    display: flex;
    flex-direction: column;
  }
  .sources section + section {
    border-left: none;
  }
  .sources section:not(:last-child) {
    border-top: 1px solid var(--edge);
  }
  .sources section:last-child {
    order: -1;
  }
  .sources dl {
    grid-template-columns: 78px minmax(0, 1fr);
  }
}
</style>
