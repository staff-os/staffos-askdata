<script setup lang="ts">
import { ref, computed, onMounted, watch, useId } from "vue";
import {
  Search,
  UserRound,
  Building2,
  X,
  ChevronRight,
  ChevronLeft,
  Check,
} from "lucide-vue-next";
import { api } from "../api";
import { label } from "./policy";
import type { Subject } from "./scopes";
const props = defineProps<{
  url: string;
  kind: string;
  directory: boolean;
  locked: boolean;
  existing: string[];
  inspect?: boolean;
  memberOf?: string;
  confirmed?: Subject;
}>();
const emit = defineEmits<{ member: [subject: Subject] }>();
const titleId = useId();
const key = defineModel<string>({ required: true });
const chosen = ref<Subject>();
const modal = ref<HTMLDialogElement>();
const term = ref("");
const previous = ref("");
const page = ref(1);
const more = ref(false);
const items = ref<Subject[]>([]);
const pending = ref(false);
const message = ref("");
const person = computed(() => props.kind === "user");
const title = computed(() => (person.value ? "人员" : "主组织"));
const icon = computed(() => (person.value ? UserRound : Building2));
const hint = computed(() =>
  !props.directory
    ? "输入问数策略中的编号"
    : person.value
      ? "搜索姓名、账号或工号"
      : "搜索组织名称或编码",
);
const selected = computed(() => !key.value.endsWith("-"));
let serial = 0;
async function search(index: number, exact = false) {
  const attempt = ++serial;
  pending.value = true;
  items.value = [];
  more.value = false;
  page.value = index;
  message.value = "";
  previous.value = term.value.trim();
  try {
    const data = await api<{
      items: Subject[];
      more: boolean;
      directory: boolean;
    }>(props.url + "&action=subjects", {
      kind: props.kind,
      page: index,
      keyword: previous.value,
      subject: exact ? key.value : undefined,
    });
    if (serial !== attempt) return;
    if (data.directory !== props.directory)
      throw Error("目录权限已变更，请刷新");
    if (exact) {
      chosen.value = data.items[0];
      if (!chosen.value) message.value = "当前无法核对该对象。仍可停用原规则。";
    } else {
      items.value = data.items;
      more.value = data.more;
    }
  } catch (e) {
    if (attempt === serial)
      message.value = e instanceof Error ? e.message : "目录暂不可用";
  } finally {
    if (attempt === serial) pending.value = false;
  }
}
// 预览会重新读取人员详情，期间调岗时同步刷新左侧资料。
watch(
  () => props.confirmed,
  (current) => {
    if (current?.verified && current.key === key.value) {
      chosen.value = current;
      message.value = "";
    }
  },
  { immediate: true },
);
onMounted(() => {
  if (props.locked) void search(1, true);
});
function open() {
  term.value = "";
  modal.value?.showModal();
  void search(1);
}
function close() {
  serial++;
  pending.value = false;
  message.value = "";
  items.value = [];
  modal.value?.close();
}
function select(s: Subject) {
  if (props.memberOf) {
    if (s.primary !== props.memberOf || props.existing.includes(s.key)) return;
    emit("member", s);
  } else {
    chosen.value = s;
    key.value = s.key;
  }
  close();
}
</script>
<template>
  <div class="subject">
    <button v-if="memberOf" type="button" @click="open">
      <Search :size="15" />添加核对成员
    </button>
    <div v-else class="subject-identity">
      <component :is="icon" :size="20" />
      <div v-if="selected">
        <b>{{ chosen?.name || label(key) }}</b>
        <small v-if="chosen?.name">{{ chosen.code }} · {{ label(key) }}</small>
        <small v-if="chosen?.organization"
          >主组织 · {{ chosen.organization }}</small
        >
        <small v-if="!directory">仅核对本租户的问数策略编号</small>
      </div>
      <span v-else>尚未选择{{ title }}</span>
      <button v-if="!locked" type="button" @click="open">
        <Search :size="15" />{{ selected ? "更换" : "选择" }}{{ title }}
      </button>
    </div>
    <small v-if="locked && message" class="warning">{{ message }}</small>
    <dialog ref="modal" :aria-labelledby="titleId" @cancel.prevent="close">
      <div class="subject-head">
        <strong :id="titleId">{{
          memberOf ? "选择核对成员" : "选择" + title
        }}</strong>
        <button type="button" aria-label="关闭选择" @click="close">
          <X :size="18" />
        </button>
      </div>
      <div class="subject-main">
        <small>{{
          directory
            ? person
              ? "StaffOS 用户目录 · 请根据账号和主组织区分同名人员"
              : "StaffOS 组织目录 · 只匹配当前主组织，不含下级组织"
            : "仅列出本租户已有有效问数策略的编号。当前账号无对应的 StaffOS 目录权限。"
        }}</small>
        <form @submit.prevent="search(1)">
          <input
            v-model="term"
            maxlength="60"
            autofocus
            type="search"
            :aria-label="memberOf ? '搜索核对成员' : '搜索授权候选'"
            :placeholder="hint"
          />
          <button
            class="primary"
            type="submit"
            :disabled="pending"
            :aria-label="memberOf ? '查找成员' : '查找候选'"
          >
            <Search :size="16" />搜索
          </button>
        </form>
        <div aria-live="polite" :aria-busy="pending" class="subject-results">
          <div v-if="pending" class="empty">正在核对…</div>
          <div v-else-if="message" class="empty">{{ message }}</div>
          <div v-else-if="!items.length" class="empty">
            <component :is="icon" :size="30" />{{
              directory && !previous
                ? hint
                : more
                  ? "本页无可选对象，请翻页"
                  : "没有找到符合条件的" + title
            }}
          </div>
          <button
            v-for="s in items"
            :key="s.key"
            type="button"
            :disabled="
              (!!memberOf && s.primary !== memberOf) ||
              existing.includes(s.key) ||
              previous !== term.trim()
            "
            :aria-pressed="key === s.key"
            @click="select(s)"
          >
            <component :is="icon" :size="18" />
            <span
              ><b>{{ s.name || label(s.key) }}</b
              ><small v-if="s.name">{{ s.code }} · {{ label(s.key) }}</small
              ><small v-if="s.organization"
                >主组织 · {{ s.organization }}</small
              ></span
            >
            <small v-if="memberOf && s.primary !== memberOf">主组织不符</small>
            <small v-else-if="existing.includes(s.key)">{{
              memberOf || inspect ? "已选择" : "已有授权"
            }}</small>
            <Check v-else-if="key === s.key" :size="16" />
            <ChevronRight v-else :size="16" />
          </button>
        </div>
      </div>
      <div class="subject-foot">
        <small>{{
          memberOf
            ? "仅可选当前主组织成员，不含下级组织"
            : inspect
              ? "选择后自动核对，不修改授权"
              : "已有授权请返回列表编辑"
        }}</small>
        <template v-if="page > 1 || more">
          <button
            :disabled="pending || page === 1 || previous !== term.trim()"
            @click="search(page - 1)"
            aria-label="上一页"
          >
            <ChevronLeft :size="15" />
          </button>
          {{ page }}
          <button
            :disabled="pending || !more || previous !== term.trim()"
            @click="search(page + 1)"
            aria-label="下一页"
          >
            <ChevronRight :size="15" />
          </button>
        </template>
      </div>
    </dialog>
  </div>
</template>
<style scoped>
.subject {
  min-width: 0;
  overflow-wrap: anywhere;
}
.subject-identity,
form,
.subject-head,
.subject-foot,
.subject-results button {
  display: flex;
  align-items: center;
  gap: 12px;
}
.subject-identity {
  background: var(--bg);
  padding: 12px 14px;
  border-radius: 7px;
  margin: 10px 0 16px;
}
.subject-identity svg,
.subject-results svg {
  color: var(--green);
  flex: none;
}
.subject-identity button,
.subject-head button {
  margin-left: auto;
  white-space: nowrap;
  flex: none;
}
.subject small {
  display: block;
  font-size: 13px;
  line-height: 1.55;
}
dialog {
  padding: 0;
  border: 0;
  border-radius: 12px;
  background: var(--panel);
  color: var(--ink);
  width: min(540px, 94vw);
  max-height: 95dvh;
  box-shadow: 0 24px 70px #14264440;
}
dialog::backdrop {
  background: #0e1f395e;
}
.subject-head,
.subject-foot {
  padding: 12px 20px;
}
.subject-head {
  border-bottom: 1px solid var(--edge);
  font-size: 17px;
}
.subject-head button,
.subject-foot button {
  padding: 8px;
  border: none;
  color: var(--green);
}
.subject-main {
  padding: 16px 20px 4px;
}
.subject form {
  margin: 12px 0;
}
.subject form input {
  margin: 0;
  min-width: 0;
}
form button {
  flex: none;
}
.subject-results {
  height: min(306px, 41dvh);
  overflow: auto;
}
.subject-results button {
  width: 100%;
  text-align: left;
  justify-content: flex-start;
  padding: 12px;
  border: 0;
  border-radius: 7px;
}
.subject-results button span {
  flex: 1;
  min-width: 0;
}
.subject-results button:hover {
  background: var(--bg);
}
.empty {
  height: 100%;
  display: grid;
  gap: 12px;
  place-content: center;
  justify-items: center;
  color: var(--muted);
}
.subject-foot {
  min-height: 52px;
  border-top: 1px solid var(--edge);
}
.subject-foot small {
  margin-right: auto;
}
@media (max-width: 580px) {
  .subject-identity {
    flex-wrap: wrap;
  }
  .subject-identity > div {
    flex: 1;
  }
  .subject-main {
    padding: 12px;
  }
  .subject-foot {
    gap: 6px;
    padding: 8px 12px;
  }
  .subject-head {
    padding: 10px 12px;
  }
}
</style>
