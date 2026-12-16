<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ContactRound,
  NotebookText,
  PencilLine,
  X,
  Search,
  CircleCheck,
  ShieldCheck,
} from "lucide-vue-next";
import { api, busy } from "../api";
import { askDiscard } from "../leave";
import {
  ownerName,
  contactName,
  type Contact,
  type Properties,
} from "./properties";
import { time, type Source } from "./model";

const props = defineProps<{
  source: Source;
  card?: Properties;
  manage: boolean;
  directory: boolean;
}>();
const emit = defineEmits<{ refresh: [] }>();
const modal = ref<HTMLDialogElement>();
const name = ref(""),
  description = ref("");
const mode = ref<"keep" | "clear" | "self" | "assign">("keep");
const keyword = ref(""),
  page = ref(1),
  more = ref(false),
  found = ref<Contact[]>(),
  selected = ref<Contact>();
const loading = ref(false),
  saving = ref(false),
  failure = ref(""),
  stale = ref(false);
let request = 0;
const changed = computed(
  () =>
    name.value.trim() !== props.source.name ||
    description.value.trim() !== (props.card?.description ?? "") ||
    mode.value !== "keep",
);
const valid = computed(
  () =>
    changed.value &&
    !!name.value.trim() &&
    (mode.value !== "assign" || !!selected.value),
);
function resetSearch() {
  request++;
  loading.value = false;
  found.value = undefined;
  page.value = 1;
  selected.value = undefined;
}
watch(keyword, resetSearch, { flush: "sync" });
function open() {
  name.value = props.source.name;
  description.value = props.card?.description ?? "";
  mode.value = "keep";
  keyword.value = "";
  resetSearch();
  failure.value = "";
  stale.value = false;
  modal.value?.showModal();
}
async function close(refresh = false) {
  if (saving.value) return;
  if (
    changed.value &&
    !(await askDiscard(
      "连接属性",
      "连接名称、业务说明和负责人将保留修改前的内容。",
      refresh ? "放弃并刷新" : "放弃修改",
    ))
  )
    return;
  resetSearch();
  modal.value?.close();
  if (refresh) emit("refresh");
}
async function search(n: number) {
  const text = keyword.value.trim();
  if (!text || loading.value || saving.value) return;
  const key = ++request;
  failure.value = "";
  selected.value = undefined;
  found.value = undefined;
  loading.value = true;
  try {
    const result = await api<{ items: Contact[]; more: boolean }>(
      "sources?properties=contacts",
      { keyword: text, page: n },
    );
    if (key !== request) return;
    found.value = result.items;
    more.value = result.more;
    page.value = n;
  } catch (e) {
    if (key === request)
      failure.value = e instanceof Error ? e.message : "暂时无法查询人员";
  } finally {
    if (key === request) loading.value = false;
  }
}
async function save() {
  if (!valid.value || saving.value || stale.value) return;
  saving.value = true;
  failure.value = "";
  try {
    await api("sources?properties=save", {
      id: props.source.id,
      revision: props.source.revision,
      original: props.source.name,
      token: props.card?.token,
      name: name.value.trim(),
      description: description.value.trim(),
      mode: mode.value,
      contact: mode.value === "assign" ? selected.value?.id : undefined,
    });
    modal.value?.close();
    emit("refresh");
  } catch (e) {
    failure.value = e instanceof Error ? e.message : "保存失败，请重试";
    stale.value = (e as { status?: number }).status === 409;
  } finally {
    saving.value = false;
  }
}
</script>
<template>
  <section class="properties" aria-label="连接属性">
    <div class="summary">
      <ContactRound :size="18" />
      <div>
        <small>业务负责人</small><strong>{{ ownerName(card) }}</strong>
      </div>
    </div>
    <div class="summary">
      <NotebookText :size="18" />
      <div>
        <small>业务说明</small>
        <p :class="{ empty: !card?.description }">
          {{ card?.description || "暂无说明" }}
        </p>
      </div>
    </div>
    <div class="edit">
      <button v-if="manage" :disabled="busy" @click="open">
        <PencilLine :size="15" />编辑属性
      </button>
      <small v-if="card">更新于 {{ time(card.updated) }}</small>
    </div>
    <dialog
      ref="modal"
      aria-labelledby="properties-title"
      @cancel.prevent="close()"
    >
      <header>
        <h2 id="properties-title">编辑连接属性</h2>
        <button
          class="dc-link"
          aria-label="关闭属性"
          :disabled="saving"
          @click="close()"
        >
          <X :size="18" />
        </button>
      </header>
      <div class="body">
        <div class="hint">
          <ShieldCheck :size="18" /><span
            >只更新业务信息。配置仍为 v{{
              source.revision
            }}，不影响供数、排期或数据权限。</span
          >
        </div>
        <label
          >连接名称<input
            autofocus
            v-model="name"
            aria-label="连接名称"
            :disabled="saving"
            maxlength="64"
        /></label>
        <label
          >业务说明<textarea
            aria-label="业务说明"
            placeholder="说明数据用途、更新约定和使用注意事项"
            v-model="description"
            rows="3"
            :disabled="saving"
            maxlength="300"
          ></textarea>
        </label>
        <div class="hintline">
          <small>请勿填写密码、密钥或客户明细</small
          ><small>{{ description.length }} / 300</small>
        </div>
        <label
          >业务负责人<select
            aria-label="业务负责人"
            v-model="mode"
            :disabled="saving"
            @change="resetSearch"
          >
            <option value="keep">保持原状 · {{ ownerName(card) }}</option>
            <option v-if="!card?.mine" value="self">由我负责</option>
            <option v-if="directory" value="assign">指定其他人员</option>
            <option v-if="card?.assigned" value="clear">取消分配</option>
          </select></label
        >
        <template v-if="mode === 'assign'">
          <form class="lookup" @submit.prevent="search(1)">
            <input
              aria-label="查找负责人"
              placeholder="输入姓名或账号"
              maxlength="60"
              v-model="keyword"
              :disabled="saving"
            />
            <button :disabled="!keyword.trim() || loading || saving">
              <Search :size="14" />{{ loading ? "查找中" : "查找" }}
            </button>
          </form>
          <template v-if="found">
            <div class="people" aria-label="可选负责人" role="group">
              <button
                v-for="person in found"
                :key="person.id"
                :disabled="saving"
                :aria-pressed="selected?.id === person.id"
                @click="selected = person"
              >
                <span
                  >{{ contactName(person)
                  }}<small
                    >{{ person.organization || "未标注组织" }} ·
                    {{ person.id }}</small
                  ></span
                ><CircleCheck v-if="selected?.id === person.id" :size="16" />
              </button>
              <small v-if="!found.length"
                >本页没有符合问数数据范围的可用账号</small
              >
            </div>
            <div v-if="page > 1 || more" class="pager">
              <button
                :disabled="page === 1 || saving"
                @click="search(page - 1)"
              >
                上一页</button
              >第 {{ page }} 页<button
                :disabled="!more || saving"
                @click="search(page + 1)"
              >
                下一页
              </button>
            </div>
          </template>
        </template>
        <small
          >负责人仅用于业务联络。{{
            directory
              ? "指定他人时会重新核验账号。"
              : "指定其他人员需要 StaffOS 人员目录权限。"
          }}</small
        >
        <p v-if="failure" role="alert">{{ failure }}</p>
      </div>
      <footer>
        <button :disabled="saving" @click="close()">取消</button
        ><button v-if="stale" class="primary" @click="close(true)">
          刷新属性</button
        ><button
          v-else
          class="primary"
          :disabled="saving || !valid"
          @click="save"
        >
          {{ saving ? "正在保存" : "保存属性" }}
        </button>
      </footer>
    </dialog>
  </section>
</template>
<style scoped>
.properties {
  display: grid;
  grid-template-columns: minmax(150px, 1fr) minmax(0, 2fr) auto;
  gap: 18px;
  padding: 18px 0 0;
  border-top: 1px solid var(--edge);
  margin-top: 18px;
  font-size: 14px;
  align-items: start;
  overflow-wrap: anywhere;
}
.summary,
.hint,
.lookup,
.pager,
header,
footer,
.hintline {
  display: flex;
  align-items: center;
  gap: 10px;
}
.summary,
.hint {
  align-items: flex-start;
}
.summary > svg,
.hint > svg {
  color: var(--green);
  flex: none;
  margin-top: 2px;
}
p {
  margin: 0;
  white-space: pre-wrap;
  line-height: 1.65;
}
.edit {
  text-align: right;
}
.properties small {
  display: block;
  margin: 3px 0 5px;
  font-weight: 400;
  font-size: 12px;
  color: var(--muted);
}
.empty {
  color: var(--muted);
}
dialog {
  background: var(--panel);
  color: var(--ink);
  padding: 0;
  border-radius: 14px;
  border: 1px solid var(--edge);
  box-shadow: 0 18px 60px #07173730;
  width: min(520px, calc(100vw - 30px));
  max-height: calc(100dvh - 36px);
  margin: auto;
}
dialog[open] {
  display: flex;
  flex-direction: column;
}
dialog::backdrop {
  background: #0e1c3566;
}
header,
footer {
  padding: 14px 22px;
  flex: none;
}
header,
.hintline {
  justify-content: space-between;
}
header {
  border-bottom: 1px solid var(--edge);
}
header h2 {
  font-size: 17px;
  margin: 0;
}
footer {
  border-top: 1px solid var(--edge);
  justify-content: flex-end;
}
.body {
  overflow: auto;
  padding: 20px 22px;
  overscroll-behavior: contain;
}
.hint {
  background: var(--bg);
  border-radius: 8px;
  color: var(--muted);
  padding: 12px;
  font-size: 13px;
  line-height: 1.6;
}
label {
  display: grid;
  gap: 7px;
  margin-top: 16px;
  font-weight: 600;
  min-width: 0;
}
label select,
label input,
textarea,
.lookup input {
  min-width: 0;
  font-weight: 400;
  width: 100%;
}
textarea {
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 6px;
  padding: 10px;
  color: inherit;
  resize: vertical;
  font: inherit;
  font-weight: 400;
  line-height: 1.6;
}
.lookup {
  margin-top: 10px;
}
.lookup button {
  flex: none;
}
.people {
  max-height: 175px;
  overflow: auto;
  display: grid;
  gap: 6px;
  margin-top: 8px;
}
.people button {
  justify-content: space-between;
  text-align: left;
  white-space: normal;
}
.people [aria-pressed="true"] {
  border-color: var(--green);
  color: var(--green);
}
.pager {
  justify-content: center;
  margin-top: 8px;
}
[role="alert"] {
  color: #b42318;
  margin-top: 10px;
}
@media (max-width: 680px) {
  .properties {
    grid-template-columns: 1fr;
    gap: 12px;
  }
  .edit {
    text-align: left;
  }
  header,
  footer,
  .body {
    padding: 14px;
  }
  .body label {
    font-size: 13px;
  }
}
</style>
