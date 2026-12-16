<script setup lang="ts">
import { ref, onMounted, computed } from "vue";
import {
  Plus,
  ScanSearch,
  RefreshCw,
  History,
  ShieldCheck,
  UserRound,
  Building2,
  Pencil,
  Search,
} from "lucide-vue-next";
import { api, allowed, busy, run, loadPage, type Catalog } from "./api";
import {
  changes,
  facts,
  label,
  starter,
  state,
  type Policy,
  type PolicyDirectory,
} from "./governance/policy";
import PolicyInspection from "./governance/PolicyInspection.vue";
import GrantEditor from "./governance/GrantEditor.vue";
import AuditLog from "./governance/AuditLog.vue";
import "./governance/governance.css";
const props = defineProps<{
  tab: string;
  cat: Catalog;
  refresh: () => Promise<void>;
}>();
const directory = ref<PolicyDirectory>(),
  editing = ref<Policy>(),
  form = ref<InstanceType<typeof GrantEditor>>();
defineExpose({ canLeave: () => form.value?.canLeave() ?? true });
const prefix = ref(""),
  q = ref(""),
  status = ref(""),
  selected = ref("");
const inspecting = ref(false);
const canWrite = computed(() => allowed(props.cat, "access:manage"));
const list = computed(
  () =>
    directory.value?.policies.filter(
      (p) =>
        p.subject.startsWith(prefix.value) &&
        (!status.value || state(p) === status.value) &&
        [p.subject, label(p.subject), ...p.regions, ...(p.domains || [])].some(
          (x) => x.includes(q.value),
        ),
    ) || [],
);
const item = computed(
  () => list.value.find((p) => p.subject === selected.value) || list.value[0],
);
const history = computed(
  () =>
    directory.value?.history.filter(
      (v) => v.after.subject === item.value?.subject,
    ) || [],
);
async function load() {
  directory.value = await api<PolicyDirectory>("policies?workspace=true");
}
async function saved(key: string) {
  editing.value = undefined;
  await load();
  await props.refresh();
  selected.value = key;
  q.value = "";
  prefix.value = "";
  status.value = "";
  window.scrollTo(0, 0);
}
async function closeInspection(key?: string) {
  await load();
  if (key) {
    if (!directory.value?.policies.some((p) => p.subject === key))
      throw Error("原授权已变化，请重新核验");
    selected.value = key;
    q.value = "";
    prefix.value = "";
    status.value = "";
  }
  inspecting.value = false;
  window.scrollTo(0, 0);
}
function edit(p: Policy) {
  editing.value = p;
  window.scrollTo(0, 0);
}
onMounted(() => {
  if (props.tab === "数据权限") loadPage(load);
});
</script>
<template>
  <div class="governance">
    <AuditLog v-if="tab === '审计记录'" />
    <PolicyInspection
      v-else-if="inspecting && directory"
      :directory="directory"
      :regions="cat.regions"
      @back="(key) => run(() => closeInspection(key))"
    />
    <GrantEditor
      v-else-if="editing && directory"
      ref="form"
      :directory="directory"
      :cat="cat"
      :initial="editing"
      :saved="saved"
      @close="editing = undefined"
    />
    <template v-else>
      <div class="title">
        <div>
          <h1>数据权限</h1>
          <p>销售流水 · 个人与主组织取交集，停用优先</p>
        </div>
        <div class="gv-row">
          <button @click="run(load)" :disabled="busy" aria-label="刷新授权">
            <RefreshCw :size="16" />
          </button>
          <button
            v-if="canWrite && (directory?.people || directory?.organizations)"
            :disabled="busy"
            @click="inspecting = true"
          >
            <ScanSearch :size="16" />权限排查
          </button>
          <button
            class="primary"
            v-if="canWrite"
            @click="edit(starter())"
            :disabled="busy || !directory"
          >
            <Plus :size="16" />新增授权
          </button>
        </div>
      </div>
      <div class="gv-layout" v-if="directory">
        <div class="gv-table">
          <div class="gv-controls">
            <div>
              <Search :size="16" /><input
                v-model.trim="q"
                type="search"
                aria-label="搜索授权"
                placeholder="编号、区域或业务域"
              />
            </div>
            <select v-model="prefix" aria-label="主体筛选">
              <option value="">全部主体</option>
              <option value="user-">个人</option>
              <option value="org-">组织</option>
            </select>
            <select v-model="status" aria-label="授权状态">
              <option value="">全部状态</option>
              <option>生效中</option>
              <option>已停用</option>
              <option>已过期</option>
            </select>
          </div>
          <div class="gv-line gv-head">
            <span>授权主体</span><span>行列范围</span><span>状态</span>
          </div>
          <button
            v-for="p in list"
            :key="p.subject"
            class="gv-line"
            :aria-pressed="p.subject === item.subject"
            @click="selected = p.subject"
          >
            <span
              ><component
                :is="p.subject.startsWith('org-') ? Building2 : UserRound"
                :size="16"
              />
              {{ label(p.subject)
              }}<small>{{ p.metrics.length }} 项基础指标</small></span
            >
            <span
              >{{
                p.regions.length === cat.regions.length
                  ? "全部区域"
                  : p.regions.join("、") || "未授权"
              }}<small
                >{{ p.channel ? "可用渠道" : "禁用渠道" }} ·
                {{
                  p.domains?.length ? p.domains.length + " 个域" : "全部业务域"
                }}</small
              ></span
            >
            <span
              ><b :class="{ ok: state(p) === '生效中' }">{{ state(p) }}</b
              ><small>{{
                p.expiresAt
                  ? new Date(p.expiresAt).toLocaleDateString()
                  : "长期"
              }}</small></span
            >
          </button>
          <p v-if="!list.length">
            {{
              directory.policies.length
                ? "无匹配授权，请调整筛选。"
                : "暂无个人或组织授权，请先新增授权。"
            }}
          </p>
          <small v-else>共 {{ list.length }} 条授权</small>
        </div>
        <aside v-if="item">
          <div class="title">
            <h2>{{ label(item.subject) }}</h2>
            <button
              v-if="canWrite"
              @click="edit(item)"
              :disabled="
                busy ||
                [directory.self, directory.organization].includes(item.subject)
              "
            >
              <Pencil :size="14" />编辑授权
            </button>
          </div>
          <small>本条策略 · 销售流水</small>
          <dl>
            <template v-for="(value, k) of facts(item)" :key="k"
              ><dt>{{ k }}</dt>
              <dd>{{ value }}</dd></template
            >
          </dl>
          <div class="gv-note">
            本条规则尚未与其他策略合并。个人与主组织同时有授权时，按交集查询。
          </div>
          <h3><History :size="16" />变更记录</h3>
          <p v-if="!history.length">最近 200 次变更中无此主体的记录。</p>
          <details v-for="(v, i) in history" :key="v.id" :open="i === 0">
            <summary>
              {{ new Date(v.time).toLocaleString() }} ·
              {{
                !v.before
                  ? "新增"
                  : !v.after.enabled
                    ? "停用"
                    : v.before.enabled
                      ? "调整"
                      : "重新启用"
              }}
            </summary>
            <small>操作人 {{ v.actor }} · 版本 {{ v.id.slice(0, 8) }}</small>
            <div class="gv-diff">
              <div
                v-for="field in changes(v.before, v.after)"
                :key="field.label"
              >
                <small>{{ field.label }}</small
                ><span
                  ><del v-if="field.from">{{ field.from }}</del
                  >{{ field.from ? " → " : "" }}{{ field.to }}</span
                >
              </div>
            </div>
          </details>
        </aside>
        <aside v-else>
          <h2><ShieldCheck :size="18" />授权前检查</h2>
          <p>先在 StaffOS 分配问数产品角色，再添加个人或组织的数据范围。</p>
          <p>
            个人和组织同时生效时，取共同的区域与指标。只要有一条停用或过期，访问就会被拒绝。
          </p>
          <small>首次管理员沿用部署时的初始化配置。</small>
        </aside>
      </div>
    </template>
  </div>
</template>
