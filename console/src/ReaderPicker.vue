<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import {
  Check,
  ChevronLeft,
  ChevronRight,
  LockKeyhole,
  Search,
  UserRoundPlus,
  UsersRound,
  X,
} from "lucide-vue-next";
import { api } from "./api";
export type Member = {
  id: string;
  name: string;
  account: string;
  organization: string;
  invalid?: boolean;
};
type Page = { directory: boolean; items: Member[]; more: boolean };
const ids = defineModel<string[]>({ required: true });
const picker = ref<HTMLDialogElement>();
const input = ref<HTMLInputElement>();
const selected = ref<Member[]>([]);
const resolving = ref(false);
const draft = ref<Member[]>([]);
const page = ref(1);
const directory = ref<boolean>();
const results = ref<Member[]>([]);
const more = ref(false);
const keyword = ref("");
const searched = ref("");
const problem = ref("");
const loading = ref(false);
const message = ref("");
let generation = 0;
const get = (params: object) => api<Page>("datasets/validate?readers", params);
const title = (m: Member) => m.name || m.account || "用户 " + m.id;
const has = (id: string) => draft.value.some((m) => m.id === id);
const invalid = computed(() => draft.value.some((m) => m.invalid));
watch(
  ids,
  async (values) => {
    const current = ++generation;
    picker.value?.close();
    message.value = "";
    selected.value = [];
    resolving.value = !!values.length;
    if (!values.length) return;
    try {
      const checked = await get({ ids: values });
      if (current !== generation) return;
      selected.value = values.map(
        (id) =>
          checked.items.find((m) => m.id === id) || {
            id,
            name: "待移除",
            invalid: true,
            account: "",
            organization: "",
          },
      );
      if (selected.value.some((m) => m.invalid))
        message.value = "有读者已不符合条件，请移除或恢复权限后重试。";
    } catch (e) {
      if (current === generation)
        message.value = e instanceof Error ? e.message : "无法核对原读者";
    } finally {
      if (current === generation) resolving.value = false;
    }
  },
  { immediate: true },
);
async function load(number = 1) {
  const current = ++generation;
  loading.value = true;
  problem.value = "";
  results.value = [];
  more.value = false;
  page.value = number;
  searched.value = keyword.value.trim();
  try {
    const data = await get({ keyword: searched.value, page: number });
    if (current !== generation) return;
    directory.value = data.directory;
    results.value = data.items;
    more.value = data.more;
  } catch (e) {
    if (current === generation)
      problem.value = e instanceof Error ? e.message : "无法读取成员";
  } finally {
    if (current === generation) loading.value = false;
  }
}
async function open() {
  draft.value =
    selected.value.length === ids.value.length
      ? [...selected.value]
      : ids.value.map((id) => ({
          id,
          name: "未核验",
          invalid: true,
          account: "",
          organization: "",
        }));
  keyword.value = "";
  picker.value?.showModal();
  await nextTick();
  input.value?.focus();
  await load();
}
function close() {
  generation++;
  picker.value?.close();
  results.value = [];
  draft.value = [];
}
function toggle(member: Member) {
  draft.value = has(member.id)
    ? draft.value.filter((m) => m.id !== member.id)
    : [...draft.value, member];
}
function apply() {
  ids.value = draft.value.map((m) => m.id);
  close();
}
</script>
<template>
  <div class="reader-box">
    <strong>问数范围</strong>
    <div class="reader-line">
      <component :is="ids.length ? UsersRound : LockKeyhole" :size="16" />
      <span aria-live="polite">{{
        ids.length ? "已选 " + ids.length + " 位读者" : "仅自己"
      }}</span>
      <button @click="open" :disabled="resolving">
        <UserRoundPlus :size="15" />{{
          resolving ? "核验中…" : ids.length ? "调整读者" : "选择读者"
        }}
      </button>
    </div>
    <div v-if="selected.length" class="reader-names">
      <span v-for="m in selected" :key="m.id"
        >{{ title(m) }}{{ m.name ? " · " + m.id : "" }}</span
      >
    </div>
    <small v-if="message" class="warning">{{ message }}</small>
    <dialog
      ref="picker"
      aria-labelledby="reader-heading"
      @cancel.prevent="close"
    >
      <header>
        <h2 id="reader-heading">选择问数读者</h2>
        <button aria-label="关闭读者选择" @click="close">
          <X :size="17" />
        </button>
      </header>
      <div class="reader-main">
        <div class="reader-find">
          <b>{{
            directory === undefined
              ? "可选范围"
              : directory
                ? "StaffOS 用户目录"
                : "已授权人员"
          }}</b>
          <small>{{
            directory === undefined
              ? "正在核对目录权限"
              : directory
                ? "仅展示问数范围完整的可用账号。"
                : "仅显示已有完整个人授权的编号。账号与组织权限在查询时校验。"
          }}</small>
          <form @submit.prevent="load()">
            <input
              ref="input"
              aria-label="搜索读者"
              maxlength="60"
              v-model="keyword"
              :placeholder="directory ? '输入姓名、账号或工号' : '输入用户编号'"
            />
            <button type="submit" aria-label="查找读者" :disabled="loading">
              <Search :size="16" />搜索
            </button>
          </form>
          <div class="reader-scroll" aria-live="polite" :aria-busy="loading">
            <p v-if="loading">正在核对读者…</p>
            <p v-else-if="problem" class="warning">{{ problem }}</p>
            <p v-else-if="!results.length">
              {{
                directory && !searched
                  ? "输入关键词查找本租户成员"
                  : more
                    ? "本页暂无符合条件的成员，请翻页查看"
                    : "没有符合条件的成员"
              }}
            </p>
            <button
              v-for="m in results"
              :key="m.id"
              class="candidate"
              :aria-pressed="has(m.id)"
              :disabled="
                keyword.trim() !== searched ||
                (!has(m.id) && draft.length >= 50)
              "
              :aria-label="'选择用户 ' + m.id"
              @click="toggle(m)"
            >
              <span class="reader-avatar">{{
                m.name?.slice(0, 1) || "#"
              }}</span>
              <span
                ><b>{{ title(m) }}</b
                ><small v-if="m.account"
                  >{{ m.account }} · {{ m.id }} {{ m.organization }}</small
                ></span
              >
              <span class="reader-check"
                ><Check v-if="has(m.id)" :size="14"
              /></span>
            </button>
          </div>
          <div class="pager" v-if="page > 1 || more">
            <button
              aria-label="读者上一页"
              :disabled="loading || page === 1 || keyword.trim() !== searched"
              @click="load(page - 1)"
            >
              <ChevronLeft :size="15" /></button
            >第 {{ page }} 页<button
              aria-label="读者下一页"
              :disabled="loading || !more || keyword.trim() !== searched"
              @click="load(page + 1)"
            >
              <ChevronRight :size="15" />
            </button>
          </div>
        </div>
        <div class="chosen">
          <div>
            <b>已选 {{ draft.length }} / 50</b
            ><button :disabled="!draft.length" @click="draft = []">
              清空读者
            </button>
          </div>
          <small v-if="invalid" class="warning">请先移除未通过核验的读者</small>
          <div class="reader-scroll">
            <p v-if="!draft.length">
              <LockKeyhole :size="20" />留空时仅自己可问数
            </p>
            <div class="reader-chip" v-for="m in draft" :key="m.id">
              <span
                >{{ title(m)
                }}<small v-if="m.name"
                  >{{ m.account }} · {{ m.id }}</small
                ></span
              >
              <button :aria-label="'移除用户 ' + m.id" @click="toggle(m)">
                <X :size="15" />
              </button>
            </div>
          </div>
        </div>
      </div>
      <footer>
        <small>发布后生效，读者仍需问数权限。</small
        ><button @click="close">取消</button
        ><button class="primary" :disabled="invalid" @click="apply">
          确定选择
        </button>
      </footer>
    </dialog>
  </div>
</template>
<style scoped>
.reader-line,
.reader-names,
header,
footer,
form,
.candidate,
.reader-chip,
.chosen > div:first-child,
.pager {
  display: flex;
  align-items: center;
  gap: 9px;
}
.reader-line {
  min-height: 41px;
  margin-top: 5px;
}
.reader-line button,
.reader-check,
.reader-chip button,
header button,
.chosen button {
  margin-left: auto;
}
footer small {
  margin: 0 auto 0 0;
}
.reader-names {
  flex-wrap: wrap;
  max-height: 90px;
  overflow: auto;
  margin-top: 5px;
}
.reader-names span,
.reader-avatar {
  background: var(--tint);
  color: var(--green);
  padding: 3px 8px;
  border-radius: 5px;
  font-size: 13px;
}
.reader-box {
  min-width: 0;
  overflow-wrap: anywhere;
}
dialog {
  padding: 0;
  color: var(--ink);
  background: var(--panel);
  width: min(820px, 96vw);
  border: none;
  border-radius: 12px;
  max-height: 94dvh;
  box-shadow: 0 20px 72px #0c223738;
}
dialog::backdrop {
  background: #0e1f395e;
}
header,
footer {
  padding: 15px 22px;
}
header {
  border-bottom: 1px solid var(--edge);
}
footer {
  border-top: 1px solid var(--edge);
}
.reader-main {
  display: grid;
  grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
}
.reader-find,
.chosen {
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  height: min(436px, 61dvh);
}
.chosen {
  background: var(--bg);
  border-left: 1px solid var(--edge);
}
.reader-scroll {
  overflow: auto;
  min-height: 0;
  flex: 1;
}
.reader-scroll p {
  text-align: center;
  padding: 30px 8px;
  color: var(--muted);
}
.reader-scroll p svg {
  display: block;
  margin: 0 auto 10px;
}
.reader-box small {
  display: block;
  font-size: 13px;
  line-height: 1.5;
}
form input {
  margin: 0;
  min-width: 0;
}
form button {
  flex: none;
}
.reader-box .candidate {
  width: 100%;
  justify-content: flex-start;
  text-align: left;
  border: 1px solid transparent;
  padding: 9px;
  font-weight: 400;
}
.reader-box .candidate[aria-pressed="true"] {
  background: var(--tint);
}
.reader-check {
  border: 1px solid var(--edge);
  border-radius: 4px;
  width: 17px;
  height: 17px;
  flex: none;
}
[aria-pressed="true"] .reader-check {
  background: var(--accent);
  color: white;
}
.reader-box header button,
.reader-box .chosen button,
.pager button {
  border: 0;
  padding: 5px;
  background: transparent;
  color: var(--green);
}
.reader-chip {
  padding: 8px 6px;
  border-bottom: 1px solid var(--edge);
}
.pager {
  justify-content: flex-end;
}
@media (max-width: 680px) {
  .reader-main {
    display: block;
  }
  .reader-find,
  .chosen {
    padding: 12px;
    height: min(40dvh, 340px);
  }
  .chosen {
    height: min(22dvh, 168px);
    border-left: 0;
    border-top: 1px solid var(--edge);
  }
  header,
  footer {
    padding: 12px;
  }
  .reader-box footer small {
    display: none;
  }
  footer button {
    flex: 1;
    white-space: nowrap;
    min-height: 42px;
  }
  .reader-box .chosen button,
  .reader-box header button {
    min-width: 34px;
    min-height: 34px;
  }
  footer {
    justify-content: flex-end;
  }
  .reader-scroll p {
    padding: 5px;
  }
}
</style>
