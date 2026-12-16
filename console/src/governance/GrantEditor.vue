<script setup lang="ts">
import { askDiscard, afterLeave } from "../leave";
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { ArrowLeft, ShieldCheck, Eye, LockKeyhole } from "lucide-vue-next";
import GrantResult from "./GrantResult.vue";
import SubjectSelect from "./SubjectSelect.vue";
import { api, busy, run, type Catalog } from "../api";
import {
  names,
  changes,
  label,
  localTime,
  type Policy,
  type PolicyDirectory,
  type Simulation,
} from "./policy";
const props = defineProps<{
  cat: Catalog;
  directory: PolicyDirectory;
  initial: Policy;
  saved: (key: string) => Promise<void>;
}>();
const emit = defineEmits<{ close: [] }>();
const form = ref<Policy>(JSON.parse(JSON.stringify(props.initial)));
const prefix = ref(form.value.subject.split("-")[0]);
const directoryEnabled = computed(() =>
  prefix.value === "user"
    ? props.directory.people
    : props.directory.organizations,
);
const ident = computed({
  get: () => form.value.subject.split("-")[1],
  set: (value: string) => {
    form.value.subject = prefix.value + "-" + value;
  },
});
const isNew = !ident.value;
const counterpart = ref(""),
  domains = ref(form.value.domains?.join("，") || ""),
  expiry = ref(localTime(form.value.expiresAt)),
  simulation = ref<Simulation>();
const choices = computed(() =>
  props.directory.policies.filter(
    (p) => !p.subject.startsWith(prefix.value + "-"),
  ),
);
const body = computed<Policy>(() => ({
  ...form.value,
  domains: domains.value.trim()
    ? [
        ...new Set(
          domains.value
            .split(/[,，、]/)
            .map((x) => x.trim())
            .filter(Boolean),
        ),
      ]
    : null,
  expiresAt:
    expiry.value === localTime(props.initial.expiresAt)
      ? props.initial.expiresAt
      : expiry.value
        ? new Date(expiry.value).toISOString()
        : null,
}));
const base = JSON.stringify(body.value);
function dirty() {
  return base !== JSON.stringify(body.value);
}
function canLeave() {
  return (
    !dirty() ||
    askDiscard(
      "权限策略",
      "离开后，本次未应用的策略修改将丢失。现有策略保持不变。",
    )
  );
}
defineExpose({ canLeave });
function protect(e: BeforeUnloadEvent) {
  if (dirty()) {
    e.preventDefault();
    e.returnValue = true;
  }
}
onMounted(() => window.addEventListener("beforeunload", protect));
onBeforeUnmount(() => window.removeEventListener("beforeunload", protect));
const warning = computed(() => {
  const p = body.value;
  if (!/^(0|[1-9][0-9]{0,18})$/.test(ident.value))
    return directoryEnabled.value
      ? "请先选择授权对象。"
      : "请填写 StaffOS 数字编号。";
  if ([props.directory.self, props.directory.organization].includes(p.subject))
    return "不能修改本人或当前主组织的授权。";
  if (isNew && props.directory.policies.some((v) => v.subject === p.subject))
    return "已有授权，请返回列表编辑原策略。";
  if (p.enabled && (!p.regions.length || !p.metrics.length))
    return "至少选择一个区域和一个基础指标。";
  if (p.enabled && p.expiresAt && Date.parse(p.expiresAt) <= Date.now())
    return "请选择未来的到期时间。";
  if (!Number.isInteger(p.minGroup) || p.minGroup < 0 || p.minGroup > 10000)
    return "分组笔数应为 0 至 10000 的整数。";
  return "";
});
watch(prefix, () => {
  ident.value = "";
  counterpart.value = "";
});
watch([body, counterpart], () => (simulation.value = undefined), {
  deep: true,
});
async function submit(apply: boolean) {
  const search = new URLSearchParams({
    action: apply ? "apply" : "preview",
    base: props.directory.heads[body.value.subject] || "",
    counterpart: counterpart.value,
    stamp: apply ? simulation.value?.stamp || "" : "",
  });
  simulation.value = undefined;
  const result = await api<Simulation>("policies?" + search, body.value);
  if (apply) await props.saved(body.value.subject);
  else simulation.value = result;
}
</script>
<template>
  <button
    class="link"
    :disabled="busy"
    @click="afterLeave(canLeave(), () => emit('close'))"
  >
    <ArrowLeft :size="15" />授权列表
  </button>
  <h1>{{ isNew ? "新增授权" : "编辑授权" }}</h1>
  <div class="gv-edit">
    <fieldset :disabled="busy">
      <h2>授权主体</h2>
      <div class="grid">
        <label
          >主体类型<select v-model="prefix" :disabled="!isNew">
            <option value="user">个人</option>
            <option value="org">组织</option>
          </select></label
        >
        <label v-if="!directoryEnabled"
          >StaffOS 编号<input
            v-model.trim="ident"
            :readonly="!isNew"
            required
            maxlength="19"
            inputmode="numeric"
            placeholder="输入数字编号"
        /></label>
      </div>
      <SubjectSelect
        v-if="directoryEnabled"
        :key="prefix"
        v-model="form.subject"
        :kind="prefix"
        :locked="!isNew"
        :directory="true"
        :confirmed="simulation?.subject"
        url="policies?workspace=true"
        :existing="directory.policies.map((p) => p.subject)"
      />
      <p v-else class="gv-note">
        无对应目录权限，无法核验身份和主组织。请与授权申请中的编号核对。
      </p>
      <div class="gv-row">
        <label class="inline"
          ><input type="checkbox" v-model="form.enabled" />启用授权</label
        ><small>停用后即使另有有效授权也将拒绝访问。</small>
      </div>
      <h2>销售流水 · 数据范围</h2>
      <b>可见区域</b>
      <div class="gv-row">
        <label class="inline" v-for="area of cat.regions" :key="area"
          ><input type="checkbox" v-model="form.regions" :value="area" />{{
            area
          }}</label
        >
        <button
          type="button"
          class="link"
          @click="
            form.regions =
              form.regions.length === cat.regions.length ? [] : [...cat.regions]
          "
        >
          {{ form.regions.length === cat.regions.length ? "清空" : "全选" }}
        </button>
      </div>
      <b>可用基础指标</b>
      <div class="gv-row">
        <label v-for="(name, k) in names" :key="k" class="inline"
          ><input type="checkbox" :value="k" v-model="form.metrics" />{{
            name
          }}</label
        >
      </div>
      <label
        >允许的业务域<input
          v-model="domains"
          placeholder="留空为全部，多个路径用逗号分隔"
      /></label>
      <div class="gv-row">
        <label class="inline"
          ><input
            type="checkbox"
            v-model="form.channel"
          />允许按渠道筛选和分组</label
        >
      </div>
      <div class="grid">
        <label
          >最少分组笔数<input
            type="number"
            min="0"
            max="10000"
            required
            v-model.number="form.minGroup"
          /><small>逐期检查，每组少于门槛将拒绝整个查询。</small></label
        >
        <label
          >有效期至（本地时间）<input
            type="datetime-local"
            step="1"
            v-model="expiry"
          /><small>留空表示长期有效。</small></label
        >
      </div>
      <small
        ><LockKeyhole :size="14" />
        样本始终脱敏。此授权不开放明文预览或明细导出。</small
      >
    </fieldset>
    <aside>
      <h2><ShieldCheck :size="18" />变更核对</h2>
      <div class="gv-diff">
        <div v-for="v of changes(isNew ? null : initial, body)" :key="v.label">
          <small>{{ v.label }}</small
          ><span
            ><del v-if="v.from">{{ v.from }}</del
            >{{ v.from ? " → " : "" }}{{ v.to }}</span
          >
        </div>
        <p v-if="!isNew && !dirty()">策略未修改，可模拟与其他主体的交集。</p>
      </div>
      <label
        >叠加模拟<select v-model="counterpart" :disabled="busy">
          <option value="">不模拟其他策略</option>
          <option v-for="p in choices" :key="p.subject" :value="p.subject">
            {{ label(p.subject) }}
          </option>
        </select></label
      >
      <p>模拟不改变组织。实际查询仍需登录和产品权限。</p>
      <p class="gv-note" v-if="warning">{{ warning }}</p>
      <button
        type="button"
        @click="run(() => submit(false))"
        :disabled="busy || !!warning"
      >
        <Eye :size="15" />预览生效范围
      </button>
      <div v-if="simulation" aria-live="polite" class="gv-results">
        <section class="gv-effective">
          <b
            >{{
              prefix === "org"
                ? "组织策略"
                : simulation.subject.verified
                  ? "个人与主组织"
                  : "个人策略"
            }}
            · 应用后</b
          >
          <small v-if="simulation.subject.verified"
            >{{ simulation.subject.name }} ·
            {{ label(simulation.subject.key) }}</small
          >
          <small v-if="simulation.subject.primary">
            {{ simulation.subject.organization || "主组织" }} ·
            {{ label(simulation.subject.primary) }} ·
            {{ simulation.matched ? "已取交集" : "未配置组织策略" }}
          </small>
          <small v-else-if="prefix === 'org'"
            >成员另有个人策略时还需取交集。</small
          >
          <small v-else-if="form.enabled">{{
            simulation.subject.verified
              ? "未设置主组织"
              : "主组织未经核验，实际范围可能更小"
          }}</small>
          <GrantResult :decision="simulation.after" />
          <details>
            <summary>查看应用前范围</summary>
            <GrantResult :decision="simulation.before" />
          </details>
        </section>
        <section v-if="counterpart" class="gv-scenario">
          <b>叠加模拟 · {{ label(counterpart) }}</b>
          <small>仅作对照，不保存模拟关系。</small>
          <GrantResult :decision="simulation.decision" />
        </section>
      </div>
      <button
        type="button"
        :class="form.enabled ? 'primary' : 'gv-danger'"
        :disabled="busy || !simulation || (!dirty() && !isNew)"
        @click="run(() => submit(true), '授权变更已生效')"
      >
        {{ form.enabled ? "应用授权" : "确认停用" }}
      </button>
    </aside>
  </div>
</template>
