<script setup lang="ts">
import { computed, ref, nextTick } from "vue";
import {
  Folder,
  FolderOpen,
  FolderPlus,
  Layers,
  Inbox,
  Check,
  Trash2,
  PencilLine,
  X,
  ArrowRight,
  Search,
} from "lucide-vue-next";
import { api, busy, run } from "../api";
import type { Source } from "./model";
import { all, directory, type Folders } from "./folders";
const props = defineProps<{
  tree: Folders;
  sources: Source[];
  manage: boolean;
  scope: string;
  chosen: Source[];
}>();
const emit = defineEmits<{
  filter: [id: string];
  updated: [tree: Folders];
  refresh: [];
}>();
const dialog = ref<HTMLDialogElement>(),
  field = ref<HTMLInputElement>();
const selected = ref(all),
  mode = ref<"create" | "edit" | "delete">(),
  moving = ref(false);
const query = ref(""),
  name = ref(""),
  parent = ref(""),
  message = ref(""),
  stale = ref(false);
const view = computed(() => directory(props.tree, props.sources));
const active = computed(
  () => view.value.options.find((f) => f.id === selected.value)!,
);
const options = computed(() =>
  view.value.options.filter(
    (f) =>
      (!moving.value || f.id !== all) &&
      f.path.toLowerCase().includes(query.value.trim().toLowerCase()),
  ),
);
const parents = computed(() =>
  view.value.options.filter(
    (f) =>
      f.level > 0 &&
      f.level < 5 &&
      (mode.value !== "edit" || !view.value.contains(selected.value, f.id)),
  ),
);
const changed = computed(
  () =>
    props.chosen.filter(
      (s) => (props.tree.assigned[s.id] ?? "") !== selected.value,
    ).length,
);
const preview = computed(() =>
  [parent.value ? view.value.title(parent.value) : "", name.value.trim()]
    .filter(Boolean)
    .join(" / "),
);
function reset() {
  mode.value = undefined;
  message.value = "";
  query.value = "";
}
function open(move = false) {
  reset();
  stale.value = false;
  moving.value = move;
  selected.value = move ? all : props.scope;
  dialog.value?.showModal();
  nextTick(() =>
    dialog.value
      ?.querySelector('[aria-pressed="true"]')
      ?.scrollIntoView({ block: "nearest" }),
  );
}
defineExpose({ open });
function begin(action: "create" | "edit" | "delete") {
  message.value = "";
  mode.value = action;
  parent.value =
    action === "create"
      ? active.value.level
        ? selected.value
        : ""
      : active.value.parent;
  name.value = action === "create" ? "" : active.value.name;
  nextTick(() => field.value?.focus());
}
function apply() {
  dialog.value?.close();
  emit("filter", selected.value);
}
function submit() {
  if (
    stale.value ||
    (moving.value && (selected.value === all || !changed.value))
  )
    return;
  if (!mode.value && !moving.value) return apply();
  const action = mode.value ?? "assign";
  const id = selected.value;
  const data =
    action === "assign"
      ? {
          id,
          sources: props.chosen.map(({ id, revision }) => ({ id, revision })),
        }
      : action === "delete"
        ? { id }
        : {
            id: action === "edit" ? id : undefined,
            parent: parent.value,
            name: name.value.trim(),
          };
  const next = active.value.parent || all;
  run(async () => {
    message.value = "";
    try {
      const tree = await api<Folders>("sources?folders=true", {
        version: props.tree.version,
        action,
        ...data,
      });
      emit("updated", tree);
      selected.value =
        action === "delete"
          ? next
          : action === "create"
            ? tree.items[tree.items.length - 1].id
            : id;
      reset();
      if (action === "assign") {
        apply();
      }
    } catch (e) {
      message.value = e instanceof Error ? e.message : "目录更新失败";
      stale.value = (e as { status?: number }).status === 409;
    }
  });
}
</script>
<template>
  <dialog
    class="folder-panel"
    ref="dialog"
    aria-labelledby="folder-heading"
    @cancel="busy && $event.preventDefault()"
  >
    <form @submit.prevent="submit">
      <header>
        <h2 id="folder-heading">
          <FolderOpen :size="19" />{{ moving ? "移动连接" : "连接目录" }}
        </h2>
        <button
          type="button"
          class="dc-link"
          aria-label="关闭目录"
          :disabled="busy"
          @click="dialog?.close()"
        >
          <X :size="18" />
        </button>
      </header>
      <div class="folder-body">
        <div class="tree">
          <div class="dc-search">
            <Search :size="15" /><input
              autofocus
              v-model="query"
              aria-label="搜索目录"
              placeholder="搜索目录或路径"
              :disabled="!!mode || busy"
              @keydown.enter.prevent
            />
          </div>
          <div class="branches">
            <button
              type="button"
              v-for="f in options"
              :key="f.id"
              :disabled="!!mode || busy"
              :aria-pressed="selected === f.id"
              :aria-label="'选择目录 ' + f.path"
              :style="{ '--step': Math.max(0, f.level - 1) }"
              @click="
                selected = f.id;
                message = '';
              "
            >
              <component
                :is="
                  f.id === all
                    ? Layers
                    : !f.id
                      ? Inbox
                      : f.id === selected
                        ? FolderOpen
                        : Folder
                "
                :size="16"
              />
              <span>{{ query ? f.path : f.name }}</span
              ><small>{{ f.count }}</small>
            </button>
            <p v-if="!options.length">没有匹配的目录</p>
          </div>
        </div>
        <div class="folder-detail">
          <template v-if="moving">
            <small>目标目录</small>
            <h3>{{ selected === all ? "请选择移动目标" : active.path }}</h3>
            <p v-if="selected === all">
              已选 {{ chosen.length }} 条连接。选择「未归类」可以移出原目录。
            </p>
            <p v-else>
              已选 {{ chosen.length }} 条，将移动
              {{ changed }} 条。连接版本、复核排期和已发布数据保持不变。
            </p>
            <ul>
              <li v-for="s in chosen" :key="s.id">
                <b>{{ s.name }}</b
                ><small>{{ view.title(tree.assigned[s.id]) }}</small>
              </li>
            </ul>
          </template>
          <template v-else-if="mode === 'delete'">
            <h3>删除空目录？</h3>
            <p>{{ active.path }}</p>
            <p>删除后无法恢复此目录。</p>
          </template>
          <template v-else-if="mode">
            <h3>{{ mode === "create" ? "新建目录" : "编辑目录" }}</h3>
            <label
              >上级目录<select v-model="parent" :disabled="busy">
                <option value="">顶级目录</option>
                <option v-for="f in parents" :key="f.id" :value="f.id">
                  {{ f.path }}
                </option>
              </select></label
            >
            <label
              >目录名称<input
                v-model="name"
                maxlength="32"
                ref="field"
                placeholder="例如，华东仓储"
                :disabled="busy"
            /></label>
            <small>保存路径</small><b>{{ preview || "请输入目录名称" }}</b>
          </template>
          <template v-else>
            <small>{{ active.level ? "当前路径" : "查看范围" }}</small>
            <h3>{{ active.path }}</h3>
            <p>
              {{ active.count }} 条连接{{ active.level ? "，含下级目录" : "" }}
            </p>
            <div v-if="manage" class="tools">
              <button
                type="button"
                :disabled="busy || active.level >= 5"
                @click="begin('create')"
              >
                <FolderPlus :size="16" />{{
                  active.level ? "新建子目录" : "新建目录"
                }}
              </button>
              <button
                type="button"
                v-if="active.level"
                :disabled="busy"
                @click="begin('edit')"
              >
                <PencilLine :size="16" />编辑目录
              </button>
              <button
                type="button"
                v-if="active.level"
                :disabled="
                  busy ||
                  !!active.count ||
                  tree.items.some((f) => f.parent === selected)
                "
                @click="begin('delete')"
              >
                <Trash2 :size="16" />删除目录
              </button>
            </div>
            <p v-if="manage && active.level">
              改名和调整上级会同步给本租户管理员。仅能删除空目录。
            </p>
            <p v-else>新接入的连接在「未归类」中。目录不改变业务数据权限。</p>
          </template>
        </div>
      </div>
      <p v-if="message" class="problem" role="alert">{{ message }}</p>
      <footer>
        <button
          type="button"
          :disabled="busy"
          @click="mode && !stale ? reset() : dialog?.close()"
        >
          取消
        </button>
        <button
          v-if="stale"
          type="button"
          class="primary"
          @click="
            dialog?.close();
            emit('refresh');
          "
        >
          重新加载目录
        </button>
        <button
          v-else
          type="submit"
          class="primary"
          :disabled="
            busy ||
            (moving && (selected === all || !changed)) ||
            (!!mode && mode !== 'delete' && !name.trim())
          "
        >
          {{
            moving
              ? "确认移动"
              : mode === "delete"
                ? "确认删除目录"
                : mode
                  ? "保存目录"
                  : "查看连接"
          }}<component :is="!mode && !moving ? ArrowRight : Check" :size="15" />
        </button>
      </footer>
    </form>
  </dialog>
</template>
<style scoped>
.dc .folder-panel {
  width: min(720px, 95vw);
  max-height: 92dvh;
  padding: 0;
  border: 1px solid var(--edge);
  border-radius: 12px;
  background: var(--panel);
  color: inherit;
  box-shadow: 0 20px 80px #15284b24;
}
.folder-panel::backdrop {
  background: #12233c58;
}
.folder-panel header,
.folder-panel footer {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px 22px;
}
.folder-panel header {
  justify-content: space-between;
  border-bottom: 1px solid var(--edge);
}
.folder-panel footer {
  justify-content: flex-end;
  border-top: 1px solid var(--edge);
}
.folder-body {
  display: grid;
  grid-template-columns: 47% 1fr;
  overflow-wrap: anywhere;
}
.tree {
  background: var(--bg);
  padding: 16px;
  min-width: 0;
}
.tree .dc-search {
  width: 100%;
  background: var(--panel);
}
.branches {
  overflow: auto;
  height: 315px;
  margin-top: 12px;
}
.branches button {
  width: 100%;
  padding: 9px 10px 9px calc(10px + var(--step) * 15px);
  border: none;
  box-shadow: none;
  background: transparent;
  text-align: left;
  justify-content: flex-start;
  gap: 8px;
  margin: 2px 0;
}
.branches button[aria-pressed="true"] {
  color: var(--green);
  background: var(--tint);
  font-weight: 600;
  box-shadow: inset 3px 0 var(--green);
}
.branches button:hover {
  background: var(--panel);
}
.branches small {
  margin-left: auto;
  font-variant-numeric: tabular-nums;
}
.folder-detail {
  min-width: 0;
  padding: 24px;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 12px;
}
.folder-detail h3 {
  font-size: 17px;
  margin: 0;
}
.folder-detail p,
.folder-detail small,
.branches p {
  color: var(--muted);
  font-size: 13px;
  line-height: 1.6;
  margin: 0;
}
.folder-detail .tools {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 6px 0;
}
.tools button {
  justify-content: flex-start;
}
.folder-detail label {
  display: grid;
  gap: 6px;
  min-width: 0;
}
.folder-detail select,
.folder-detail input {
  width: 100%;
  min-width: 0;
}
.folder-detail ul {
  margin: 0;
  padding: 0;
  max-height: 206px;
  overflow: auto;
}
.folder-detail li {
  display: grid;
  gap: 3px;
  border-top: 1px solid var(--edge);
  padding: 8px 0;
}
.folder-panel .problem {
  margin: 0;
  padding: 10px 18px;
  background: var(--failure-bg);
  color: var(--failure);
}
@media (max-width: 650px) {
  .folder-body {
    display: block;
  }
  .branches {
    height: 176px;
  }
  .folder-detail {
    padding: 16px;
    gap: 7px;
  }
  .folder-detail ul {
    max-height: 100px;
  }
  .folder-detail .tools {
    flex-direction: row;
    flex-wrap: wrap;
    margin: 0;
  }
  .folder-panel footer {
    position: sticky;
    bottom: 0;
    background: var(--panel);
  }
}
</style>
