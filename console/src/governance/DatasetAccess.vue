<script setup lang="ts">
import { useConfirmation } from "../confirmation";
import { askDiscard } from "../leave";
import { ref, computed, onMounted, watch } from "vue";
import {
  Plus,
  CalendarClock,
  Search,
  History,
  ShieldCheck,
  UserRound,
  Building2,
  ArrowLeft,
  RefreshCw,
  Eye,
  ListFilter,
  Columns3,
  ChartNoAxesCombined,
} from "lucide-vue-next";
import { api, allowed, busy, error, run, loadPage, type Catalog } from "../api";
import { time } from "../sources/model";
import type { Choice } from "../datasets";
import { label } from "./policy";
import {
  verdict,
  blank,
  people,
  status,
  describe,
  rowSummary,
  validRows,
  indicatorSummary,
  mode,
  setMode,
  type Directory,
  type Trial,
  type Subject,
  type Rule,
} from "./scopes";
import "../dataset.css";
import GrantExpiry from "./GrantExpiry.vue";
import GrantTransfer from "./GrantTransfer.vue";
import RowGrant from "./RowGrant.vue";
import DatasetInspection from "./DatasetInspection.vue";
import IndicatorRestrictions from "./IndicatorRestrictions.vue";
import IndicatorGrant from "./IndicatorGrant.vue";
import MemberComparison from "./MemberComparison.vue";
import SubjectSelect from "./SubjectSelect.vue";
const confirmAction = useConfirmation();
const props = defineProps<{
  dataset: Choice;
  cat: Catalog;
  refresh: () => Promise<void>;
}>();
const canWrite = computed(() => allowed(props.cat, "access:manage"));
const url = "policies?dataset=" + encodeURIComponent(props.dataset.id);
const work = ref<Directory>(),
  q = ref(""),
  active = ref(""),
  history = ref(false),
  kind = ref("");
const editing = ref(false),
  locked = ref(false),
  draft = ref(blank()),
  other = ref(""),
  trial = ref<Trial>(),
  initial = ref("");
const rules = computed(() => (work.value ? people(work.value) : []));
const visible = computed(() =>
  rules.value.filter(
    (r) =>
      r.subject.startsWith(kind.value) &&
      label(r.subject).includes(q.value.trim()),
  ),
);
const current = computed(
  () =>
    visible.value.find((r) => r.subject === active.value) || visible.value[0],
);
const actual = computed(() => work.value?.state.rules || []);
const counterpart = computed(() =>
  actual.value.filter((r) =>
    r.subject.startsWith(
      draft.value.subject.startsWith("user-") ? "org-" : "user-",
    ),
  ),
);
const legacy = (s: string) => !actual.value.some((r) => r.subject === s);
const valid = computed(
  () =>
    /^(org|user)-(0|[1-9][0-9]{0,18})$/.test(draft.value.subject) &&
    draft.value.subject !== "user-" + props.cat.user &&
    validRows(draft.value) &&
    (locked.value ||
      !rules.value.some((r) => r.subject === draft.value.subject)),
);
const customType = computed({
  get: () => draft.value.subject.split("-")[0],
  set: (s: string) => {
    draft.value.subject = s + "-";
    other.value = "";
  },
});
const members = ref<Subject[]>([]);
const compareMembers = computed(
  () =>
    customType.value === "org" &&
    work.value?.peopleDirectory &&
    work.value.orgDirectory &&
    !draft.value.subject.endsWith("-"),
);
watch(
  () => draft.value.subject,
  () => {
    members.value = [];
    other.value = "";
  },
  { flush: "sync" },
);
function addMember(person: Subject) {
  if (
    !compareMembers.value ||
    person.primary !== draft.value.subject ||
    members.value.length >= 5 ||
    members.value.some((m) => m.key === person.key)
  )
    return;
  other.value = "";
  members.value.push(person);
}
const automatic = computed(
  () =>
    customType.value === "user" &&
    work.value?.peopleDirectory &&
    draft.value.enabled,
);
const expiration = computed({
  get: () => {
    if (!draft.value.expiresAt) return "";
    const date = new Date(draft.value.expiresAt);
    return new Date(date.getTime() - date.getTimezoneOffset() * 60000)
      .toISOString()
      .slice(0, 16);
  },
  set: (v: string) => {
    draft.value.expiresAt = v ? new Date(v).toISOString() : null;
  },
});
const transfer = ref<InstanceType<typeof GrantTransfer>>();
const importing = ref(false);
async function reloadTransfer() {
  importing.value = false;
  active.value = "";
  q.value = "";
  kind.value = "";
  history.value = false;
  work.value = undefined;
  await props.refresh();
  await load();
  window.scrollTo(0, 0);
}
function closeTransfer() {
  importing.value = false;
  error.value = "";
}
const managing = ref(false);
const manager = ref<InstanceType<typeof GrantExpiry>>();
async function reloadBatch(id: string) {
  managing.value = false;
  work.value = undefined;
  history.value = true;
  q.value = id;
  kind.value = "";
  await props.refresh();
  await load();
  window.scrollTo(0, 0);
}
function matches(subject: string, id?: string) {
  const keyword = q.value.trim();
  return label(subject).includes(keyword) || !!id?.includes(keyword);
}
const inspecting = ref(false);
function fromInspection(subject: string) {
  inspecting.value = false;
  edit(rules.value.find((r) => r.subject === subject) ?? blank(subject));
}
const result = computed(
  () => trial.value?.impact?.after?.decision ?? trial.value?.decision,
);
const changed = () =>
  editing.value && initial.value !== JSON.stringify(draft.value);
const canLeave = () =>
  managing.value
    ? (manager.value?.canLeave() ?? true)
    : importing.value
      ? (transfer.value?.canLeave() ?? true)
      : !changed() ||
        askDiscard(
          "授权修改",
          "离开后，本次未应用的授权设置将丢失。现有授权保持不变。",
        );
defineExpose({ canLeave });
watch(
  [draft, other, members],
  () => {
    trial.value = undefined;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
async function load() {
  const d = await api<Directory>(url);
  if (d.state.version !== props.dataset.version)
    throw Error("数据集已换版，请刷新数据集");
  work.value = d;
}
onMounted(() => loadPage(() => load()));
function edit(rule?: Rule) {
  draft.value = rule ? JSON.parse(JSON.stringify(rule)) : blank();
  other.value = "";
  members.value = [];
  locked.value = !!rule;
  initial.value = JSON.stringify(draft.value);
  editing.value = true;
  history.value = false;
  window.scrollTo(0, 0);
}
async function cancel() {
  if (!(await canLeave())) return;
  editing.value = false;
  trial.value = undefined;
  error.value = "";
}
function payload() {
  return {
    version: props.dataset.version,
    base: work.value?.state.revision,
    rule: draft.value,
    counterpart: other.value,
    members: members.value.map((s) => s.key),
    stamp: trial.value?.stamp || "",
  };
}
async function preview() {
  trial.value = undefined;
  trial.value = await api<Trial>(url + "&action=preview", payload());
}
async function apply() {
  if (
    !trial.value ||
    !valid.value ||
    (work.value?.previous &&
      !(await confirmAction(
        "从头配置授权",
        "保存第一条新规则后，将无法整批导入旧版授权。下一步仍需确认应用。",
        "继续配置",
        "warning",
      ))) ||
    !(await confirmAction(
      "应用数据授权",
      "确认将此规则应用到「" +
        props.dataset.name +
        "」的" +
        [
          trial.value.target.name,
          trial.value.target.code,
          label(draft.value.subject),
        ]
          .filter(Boolean)
          .join(" · ") +
        (members.value.length
          ? "？此次修改对整个主组织生效，已核对的 " +
            members.value.length +
            " 人仅为抽样。"
          : "？模拟对象的规则不会改变。"),
      "应用授权",
      "warning",
    ))
  )
    return;
  try {
    await api(url + "&action=apply", payload());
  } catch (e) {
    trial.value = undefined;
    throw e;
  }
  active.value = draft.value.subject;
  editing.value = false;
  q.value = "";
  kind.value = "";
  trial.value = undefined;
  work.value = undefined;
  await props.refresh();
  await load();
  window.scrollTo(0, 0);
}
function logRule(r: Rule) {
  return [
    r.enabled ? "启用" : "停用",
    describe(r),
    r.expiresAt ? "截至 " + time(r.expiresAt) : "长期",
  ].join(" · ");
}
</script>
<template>
  <GrantTransfer
    v-if="importing && work?.previous"
    ref="transfer"
    :source="work.previous"
    :work="work"
    :dataset="dataset"
    :url="url"
    :reload="reloadTransfer"
    @back="closeTransfer"
  />
  <GrantExpiry
    v-else-if="managing && work && canWrite"
    ref="manager"
    :work="work"
    :dataset="dataset"
    :url="url"
    :reload="reloadBatch"
    @back="
      managing = false;
      error = '';
    "
  />
  <DatasetInspection
    v-else-if="inspecting && work"
    :dataset="dataset"
    :work="work"
    :url="url"
    @edit="fromInspection"
    @back="inspecting = false"
  />
  <div v-else class="ds grant">
    <div class="title">
      <div>
        <h1>
          {{
            editing
              ? locked && rules.some((r) => r.subject === draft.subject)
                ? "编辑授权"
                : "新增授权"
              : "数据集行列权限"
          }}
        </h1>
        <small
          >{{ dataset.name }} · v{{ dataset.version }} ·
          {{ work?.rows ?? "—" }} 行 · 仅本租户</small
        >
      </div>
      <button v-if="editing" :disabled="busy" @click="cancel">
        <ArrowLeft :size="16" />返回授权列表
      </button>
      <div v-else class="row">
        <button
          :disabled="busy"
          @click="
            run(async () => {
              await refresh();
              await load();
            })
          "
        >
          <RefreshCw :size="15" />刷新权限
        </button>
        <button
          v-if="work && canWrite"
          :disabled="busy"
          @click="managing = true"
        >
          <CalendarClock :size="16" />到期管理
        </button>
        <button
          v-if="work?.peopleDirectory && canWrite"
          :disabled="busy"
          @click="inspecting = true"
        >
          <Search :size="16" />按人排查</button
        ><button
          :aria-pressed="history"
          :disabled="busy"
          @click="
            history = !history;
            q = '';
          "
        >
          <History :size="16" />{{ history ? "授权列表" : "变更记录" }}
        </button>
        <button
          v-if="work && canWrite"
          class="primary"
          :disabled="busy"
          @click="edit()"
        >
          <Plus :size="16" />新增授权
        </button>
      </div>
    </div>
    <template v-if="work">
      <section v-if="history">
        <h2><History :size="17" />变更记录<small>最近 100 次</small></h2>
        <input
          aria-label="搜索变更主体"
          v-model="q"
          placeholder="人员、组织编号或批次号"
          type="search"
        />
        <p
          v-if="
            !work.history.some((v) => matches(v.after.subject, v.batch?.id))
          "
        >
          没有匹配的变更记录
        </p>
        <article
          v-for="entry in work.history.filter((v) =>
            matches(v.after.subject, v.batch?.id),
          )"
          :key="entry.id"
        >
          <b>{{ label(entry.after.subject) }} · v{{ entry.version }}</b>
          <small>{{ time(entry.time) }} · 操作人 {{ entry.actor }}</small>
          <p v-if="entry.batch">
            <button @click="q = entry.batch.id">
              {{
                entry.batch.operation === "disable" ? "批量停用" : "统一改期"
              }}
              · {{ entry.batch.count }} 条 · 批次
              {{ entry.batch.id.slice(0, 8) }}</button
            >　{{ entry.batch.reason }}
          </p>
          <p v-if="entry.before">变更前　{{ logRule(entry.before) }}</p>
          <p v-if="entry.sourceVersion">
            从数据集 v{{ entry.sourceVersion }} 整批导入 · 初始停用
          </p>
          <div>变更后　{{ logRule(entry.after) }}</div>
        </article>
      </section>
      <div v-else-if="!editing" class="browse">
        <section>
          <div class="title">
            <h2>授权对象</h2>
            <small>{{ visible.length }} / {{ rules.length }}</small>
          </div>
          <div class="find">
            <Search :size="16" /><input
              type="search"
              v-model="q"
              aria-label="搜索授权对象"
              placeholder="搜索 StaffOS 编号"
            />
          </div>
          <div class="chips">
            <button
              v-for="(v, k) in { '': '全部', 'user-': '人员', 'org-': '组织' }"
              :key="k"
              :aria-pressed="kind === k"
              @click="kind = String(k)"
            >
              {{ v }}
            </button>
          </div>
          <div class="directory">
            <button
              v-for="r in visible"
              :key="r.subject"
              :aria-pressed="current?.subject === r.subject"
              @click="active = r.subject"
            >
              <component
                :is="r.subject.startsWith('org') ? Building2 : UserRound"
                :size="16"
              /><span>{{ label(r.subject) }}</span>
              <small>{{ legacy(r.subject) ? "原授权" : status(r) }}</small>
            </button>
            <p v-if="!visible.length">
              {{ rules.length ? "未找到匹配对象" : "尚未授权其他人员" }}
            </p>
          </div>
        </section>
        <section v-if="current">
          <div class="title">
            <h2><ShieldCheck :size="18" />{{ label(current.subject) }}</h2>
            <button v-if="canWrite" :disabled="busy" @click="edit(current)">
              编辑授权
            </button>
          </div>
          <p>
            {{
              legacy(current.subject)
                ? "发布时指定的读者，仅限完整范围。显式授权优先。"
                : status(current)
            }}
            ·
            {{
              current.expiresAt ? "截至 " + time(current.expiresAt) : "长期有效"
            }}
          </p>
          <h3><ListFilter :size="16" />可访问的行</h3>
          <div class="band">
            {{ rowSummary(current) }}
          </div>
          <h3><Columns3 :size="16" />字段权限</h3>
          <div v-for="f in dataset.fields" :key="f.label" class="column">
            <span>{{ f.label }}</span
            ><small>{{ f.role === "number" ? "度量" : "维度" }}</small
            ><b>{{ mode(current, f.label) }}</b>
          </div>
          <h3><ChartNoAxesCombined :size="16" />指标范围</h3>
          <div class="band">
            {{ indicatorSummary(current, work.indicators) }}
          </div>
          <p>
            以上为单条设置。编辑时可预览计算字段的连带隐藏和另一条授权的交集。停用或过期优先拒绝。
          </p>
        </section>
        <section class="empty" v-else-if="!rules.length">
          <ShieldCheck :size="32" />
          <h2>当前仅创建者可以问数</h2>
          <p>
            按人员或主组织设置可见行、字段权限和指标范围。<br />授权前可用当前版本数据预览生效范围。
          </p>
          <template v-if="work.previous && canWrite">
            <p>
              数据集 v{{ work.previous.version }} 有
              {{ work.previous.rules.length }}
              条行列规则。可先核对字段与取值，整批导入后全部停用。
            </p>
            <button class="primary" :disabled="busy" @click="importing = true">
              核对旧版授权
            </button>
          </template>
          <button
            v-if="canWrite"
            :class="{ primary: !work.previous }"
            @click="edit()"
          >
            添加首条规则
          </button>
        </section>
      </div>
      <fieldset v-else :disabled="busy">
        <div class="editor">
          <section>
            <h2><UserRound :size="17" />授权对象</h2>
            <label
              >对象类型<select
                aria-label="对象类型"
                v-model="customType"
                :disabled="locked"
              >
                <option value="user">人员</option>
                <option value="org">主组织</option>
              </select></label
            >
            <SubjectSelect
              :key="customType"
              v-model="draft.subject"
              :kind="customType"
              :directory="
                !!(customType === 'user'
                  ? work.peopleDirectory
                  : work.orgDirectory)
              "
              :url="url"
              :locked="locked"
              :existing="rules.map((r) => r.subject)"
            />
            <div class="pair">
              <label
                >授权状态<select v-model="draft.enabled" aria-label="授权状态">
                  <option :value="true">启用</option>
                  <option :value="false">停用</option>
                </select></label
              >
              <label
                >失效时间 · 留空长期<input
                  aria-label="失效时间"
                  type="datetime-local"
                  v-model="expiration"
              /></label>
            </div>
            <RowGrant v-model="draft" :options="work.options" />
            <h2><Columns3 :size="17" />列级权限</h2>
            <p>脱敏维度合并为一组，禁止按原值筛选。隐藏会同时限制下游计算。</p>
            <div v-for="f in dataset.fields" :key="f.label" class="column">
              <span>{{ f.label }}</span
              ><small>{{ f.role === "number" ? "度量" : "维度" }}</small>
              <select
                :aria-label="f.label + '权限'"
                :value="mode(draft, f.label)"
                @change="
                  setMode(
                    draft,
                    f.label,
                    ($event.target as HTMLSelectElement).value,
                  )
                "
              >
                <option>可见</option>
                <option v-if="f.role !== 'number'">脱敏</option>
                <option>隐藏</option>
              </select>
            </div>
            <IndicatorGrant
              v-if="work.canReadIndicators"
              v-model="draft.indicatorScope"
              :options="work.indicators"
            />
            <p v-else>
              指标范围 ·
              {{ indicatorSummary(draft) }}。需要读取定义权限才能调整。
            </p>
          </section>
          <div class="preview">
            <section>
              <h2><Eye :size="18" />生效预览</h2>
              <div v-if="compareMembers" class="sample-members">
                <div class="dsbar">
                  <b>成员核对 · {{ members.length }} / 5</b>
                  <SubjectSelect
                    v-if="members.length < 5"
                    :key="draft.subject"
                    model-value="user-"
                    :url="url"
                    kind="user"
                    directory
                    :locked="false"
                    :existing="members.map((m) => m.key)"
                    :member-of="draft.subject"
                    @member="addMember"
                  />
                </div>
                <small
                  >可选。核对具体人员的实际范围，保存后影响整个主组织。</small
                >
                <div class="member-pill" v-for="m in members" :key="m.key">
                  <span>{{ m.name }} · {{ m.code || label(m.key) }}</span>
                  <button
                    class="link"
                    :aria-label="'移除核对成员 ' + (m.code || m.key)"
                    @click="members = members.filter((s) => s.key !== m.key)"
                  >
                    移除
                  </button>
                </div>
              </div>
              <p v-if="automatic" class="auto-rule">
                核对人员当前的主组织，自动叠加该组织在本数据集的规则。
              </p>
              <label v-else-if="!members.length"
                >叠加模拟<select aria-label="叠加模拟" v-model="other">
                  <option value="">仅当前规则</option>
                  <option
                    v-for="r in counterpart"
                    :value="r.subject"
                    :key="r.subject"
                  >
                    {{ label(r.subject) }} · {{ status(r) }}
                  </option>
                </select></label
              >
              <p>
                {{
                  members.length
                    ? "按人核对全局、个人、主组织规则和最小样本。"
                    : automatic
                      ? "已计入全局策略和最小样本。"
                      : "手动模拟只计算数据集规则，不核实人员归属。"
                }}实际访问还需通过平台鉴权。
              </p>
              <button class="wide" :disabled="!valid" @click="run(preview)">
                预览生效范围
              </button>
              <div v-if="result && trial" class="decision" aria-live="polite">
                <div class="verified-target">
                  <b>{{
                    [
                      trial.target.name,
                      trial.target.code,
                      label(trial.target.key),
                    ]
                      .filter(Boolean)
                      .join(" · ")
                  }}</b>
                  <small v-if="trial.automatic"
                    >当前主组织 · {{ trial.target.organization || "未设置" }}
                    {{
                      trial.target.primary ? label(trial.target.primary) : ""
                    }}</small
                  >
                  <small v-if="trial.combined"
                    >{{ trial.automatic ? "已自动叠加" : "手动叠加" }} ·
                    {{ label(trial.combined) }}</small
                  >
                  <small v-else-if="trial.automatic"
                    >没有匹配的组织规则，仅按个人规则计算</small
                  >
                  <small v-else-if="!trial.target.verified && draft.enabled"
                    >仅按问数策略编号核对</small
                  >
                </div>
                <template v-if="trial.members?.length"
                  ><MemberComparison
                    :members="trial.members"
                    :labels="dataset.fields.map((f) => f.label)"
                  />
                  <h3>仅组织规则</h3>
                  <small>下方样例未叠加个人和全局限制。</small></template
                >
                <div class="band">
                  <span>{{ result.enabled ? "可见行数" : "拒绝访问" }}</span
                  ><b>{{ result.rows }} / {{ work.rows }} 行</b>
                </div>
                <div v-if="trial.rowMatches?.length" class="row-counts">
                  <div v-for="(count, i) in trial.rowMatches" :key="i">
                    <b>第 {{ i + 1 }} 组</b
                    ><span>命中 {{ count.matched }} 行</span
                    ><span>新增 {{ count.added }} 行</span>
                  </div>
                  <small>按上方顺序计算新增行，重复命中只计一次。</small>
                </div>
                <p v-if="trial.impact?.after" class="impact">
                  修改前 · {{ verdict(trial.impact.before.decision)
                  }}<br />修改后 · {{ verdict(result) }}<br />全局策略 ·
                  {{ trial.impact.globalReason
                  }}<template v-if="trial.impact.minimum">
                    · 最小样本 {{ trial.impact.minimum }}</template
                  ><br />{{ trial.impact.after.reasons.join("、") }}
                </p>
                <template v-if="result.enabled">
                  <p v-if="!result.rows && !trial.impact">
                    当前没有匹配行，请检查条件交集。
                  </p>
                  <div class="flags" v-for="f in dataset.fields" :key="f.label">
                    <span>{{ f.label }}</span
                    ><b :class="{ live: mode(result, f.label) !== '可见' }"
                      >{{ mode(result, f.label)
                      }}{{
                        mode(result, f.label) === "隐藏" &&
                        mode(draft, f.label) !== "隐藏"
                          ? " · 联动"
                          : ""
                      }}</b
                    >
                  </div>
                  <p>
                    可用指标　{{ result.metrics.join("、") || "无"
                    }}<br />可用术语　{{ result.terms.join("、") || "无" }}
                  </p>
                  <IndicatorRestrictions :items="result.restrictions" />
                  <small>分组样例 · 最多 8 组</small>
                  <div class="scroller">
                    <table>
                      <thead>
                        <tr>
                          <th v-for="d in result.dimensions" :key="d">
                            {{ d }}
                          </th>
                          <th>行数</th>
                        </tr>
                      </thead>
                      <tbody>
                        <tr v-for="(s, i) in result.samples" :key="i">
                          <td v-for="(v, j) in s.labels" :key="j">
                            {{ v ?? "空值" }}
                          </td>
                          <td>{{ s.rows }}</td>
                        </tr>
                      </tbody>
                    </table>
                  </div>
                </template>
                <p v-else-if="!trial.impact">
                  停用或过期后，即使另一条规则有效也不能访问。
                </p>
              </div>
              <p v-else class="hint">
                请填写授权对象并完成预览。修改后需重新预览。
              </p>
              <p>启用行列权限后，数据集换版需重新授权。</p>
              <button
                class="primary wide"
                :disabled="!trial"
                @click="run(apply)"
              >
                确认应用
              </button>
            </section>
          </div>
        </div>
      </fieldset>
    </template>
  </div>
</template>
<style scoped>
.row-counts {
  display: grid;
  gap: 9px;
  margin: 0 0 14px;
}
.row-counts > div {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.row-counts span:last-child {
  color: var(--green);
}
.verified-target {
  display: grid;
  gap: 4px;
  overflow-wrap: anywhere;
  border-top: var(--rule);
  margin-top: 14px;
  padding-top: 14px;
}
.auto-rule {
  color: var(--green);
  background: var(--tint);
  padding: 10px 12px;
  border-radius: 6px;
}
.grant {
  --rule: 1px solid var(--edge);
}
.browse,
.editor {
  display: grid;
  grid-template-columns: minmax(250px, 29%) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
.editor {
  grid-template-columns: minmax(0, 1.35fr) minmax(350px, 1fr);
}
.grant section {
  margin: 0;
  border-radius: 10px;
  overflow: visible;
  min-width: 0;
}
.grant .title {
  margin: 0 0 16px;
}
.grant h2 {
  margin: 0 0 14px;
}
.grant .title h2 {
  margin: 0;
}
.grant h3 {
  margin: 18px 0 10px;
}
.grant h2:not(:first-child) {
  margin-top: 12px;
  padding-top: 17px;
  border-top: var(--rule);
}
.pair {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(0, 3fr);
  gap: 14px;
}
.sample-members {
  border-bottom: 1px solid var(--edge);
  padding-bottom: 12px;
  margin: 14px 0;
}
.sample-members .dsbar {
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.member-pill {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 5px 10px;
  margin-top: 8px;
  background: var(--tint);
  border-radius: 7px;
  overflow-wrap: anywhere;
}
.member-pill button {
  flex: none;
}
.preview {
  position: sticky;
  top: 14px;
  min-width: 0;
}
.column {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 52px 104px;
  align-items: center;
  gap: 10px;
  padding: 9px 0;
  border-top: var(--rule);
}
.column b {
  text-align: right;
  font-size: 13px;
}
.column select {
  margin: 0;
  padding: 6px 10px;
}
.flags,
.band,
.chips {
  display: flex;
  align-items: center;
  gap: 10px;
}
.hint {
  background: var(--bg);
  border-radius: 8px;
  padding: 14px;
  margin: 10px 0;
}
.flags,
.band {
  justify-content: space-between;
}
.flags {
  padding: 6px 0;
}
.band {
  background: var(--tint);
  color: var(--green);
  border-radius: 8px;
  padding: 12px;
  margin: 14px 0;
  flex-wrap: wrap;
}
.band b {
  font-size: 19px;
}
.scroller {
  overflow: auto;
  margin: 6px 0 16px;
}
.grant table {
  width: 100%;
  border-collapse: collapse;
  white-space: nowrap;
}
.grant th,
.grant td {
  text-align: left;
  border-bottom: var(--rule);
  padding: 8px;
}
.grant th {
  background: var(--bg);
}
.grant th:last-child,
.grant td:last-child {
  text-align: right;
}
.wide {
  width: 100%;
  border-color: var(--accent);
}
.wide:not(.primary) {
  color: var(--green);
}
.grant .chips {
  margin: 12px 0;
  gap: 4px;
}
.chips button {
  border: none;
  padding: 6px 10px;
}
.directory {
  max-height: 62vh;
  overflow: auto;
}
.directory button {
  border-color: transparent;
  text-align: left;
  width: 100%;
  margin: 3px 0;
  padding: 12px 8px;
}
.directory button span {
  flex: 1;
}
.grant button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
.find {
  position: relative;
}
.find svg {
  position: absolute;
  left: 11px;
  top: 13px;
  color: var(--muted);
}
.find input[type="search"] {
  padding-left: 35px;
}
.empty {
  display: grid;
  justify-items: center;
  align-content: center;
  min-height: 330px;
  text-align: center;
}
.empty svg {
  color: var(--green);
  margin-bottom: 12px;
}
.grant .empty h2 {
  border: 0;
  padding: 0;
}
article {
  padding: 18px 0;
  border-bottom: var(--rule);
}
article small {
  display: block;
  margin: 5px 0;
}
@media (max-width: 1110px) {
  .editor {
    grid-template-columns: minmax(0, 1fr);
  }
  .preview {
    position: static;
  }
}
@media (max-width: 860px) {
  .browse {
    grid-template-columns: minmax(0, 1fr);
  }
  .directory {
    max-height: 215px;
  }
  .grant section {
    padding: 16px;
  }
}
@media (max-width: 590px) {
  .pair {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
  }
  .column {
    grid-template-columns: minmax(0, 1fr) 34px 84px;
  }
}
</style>
