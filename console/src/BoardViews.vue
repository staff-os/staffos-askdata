<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import { ref, computed, watch, nextTick } from "vue";
import {
  Bookmark,
  BookmarkPlus,
  Star,
  ChevronDown,
  ChevronUp,
  Undo2,
} from "lucide-vue-next";
import { busy } from "./api";
import {
  describe,
  duplicate,
  sameView,
  type Shelf,
  type EditView,
  type PersonalView,
} from "./boardViews";
import type { CascadeMode } from "./canvas";
import type { Filter } from "./dialogue";
const confirmAction = useConfirmation();
const props = defineProps<{
  shelf: Shelf;
  mode: CascadeMode;
  path: Filter[];
}>();
const emit = defineEmits<{
  apply: [view?: PersonalView];
  edit: [edit: EditView];
}>();
const opened = ref(false),
  editing = ref<string>(),
  title = ref(""),
  pinned = ref(false),
  input = ref<HTMLInputElement>();
const active = computed(() => {
  const matches = props.shelf.items.filter((v) =>
    sameView(v, props.path, props.mode),
  );
  return matches.find((v) => v.key === props.shelf.pinned) ?? matches[0];
});
const conflict = computed(() =>
  duplicate(props.shelf.items, title.value, editing.value),
);
const selected = computed(() =>
  props.shelf.items.find((v) => v.key === editing.value),
);
const current = computed(() => describe(props.path, props.mode));
function reset() {
  editing.value = undefined;
  title.value = "";
  pinned.value = false;
}
watch(() => props.shelf.revision, reset);
watch(() => props.path, reset);
async function begin(v?: PersonalView) {
  reset();
  opened.value = true;
  editing.value = v?.key ?? "";
  title.value = v?.title ?? "";
  await nextTick();
  input.value?.focus();
}
function save() {
  if (!title.value.trim() || conflict.value || busy.value) return;
  emit(
    "edit",
    editing.value
      ? { action: "rename", key: editing.value, title: title.value.trim() }
      : { action: "create", title: title.value.trim(), pinned: pinned.value },
  );
}
async function replace(v: PersonalView) {
  if (
    await confirmAction(
      "更新个人视图",
      "用「" +
        current.value +
        "」更新「" +
        v.title +
        "」的筛选条件和联动模式？",
      "更新视图",
      "review",
    )
  )
    emit("edit", { action: "update", key: v.key });
}
async function remove(v: PersonalView) {
  if (
    await confirmAction(
      "删除个人视图",
      "将删除「" + v.title + "」。当前看板和筛选条件会保留。",
      "删除视图",
      "danger",
    )
  )
    emit("edit", { action: "delete", key: v.key });
}
</script>
<template>
  <div class="views">
    <div class="line">
      <button
        class="open"
        :aria-expanded="opened"
        aria-label="我的视图"
        :disabled="busy"
        @click="
          opened = !opened;
          reset();
        "
      >
        <Bookmark :size="16" />我的视图<span>{{ shelf.items.length }}</span
        ><component :is="opened ? ChevronUp : ChevronDown" :size="14" />
      </button>
      <span class="active" aria-live="polite">{{
        active?.title ?? (path.length ? "临时筛选" : "原始视图")
      }}</span>
      <small v-if="active && active.key === shelf.pinned">默认打开</small>
      <div class="actions">
        <button
          v-if="path.length || mode !== 'path'"
          class="link"
          :disabled="busy"
          @click="emit('apply')"
        >
          <Undo2 :size="14" />恢复原始视图
        </button>
        <button
          :disabled="busy || !path.length || shelf.items.length >= 20"
          @click="begin()"
        >
          <BookmarkPlus :size="15" />保存当前视图
        </button>
      </div>
    </div>
    <small v-if="shelf.reset"
      >授权范围已变化，原个人视图已隐藏。保存新视图会替换旧清单。</small
    >
    <div v-if="opened" class="drawer">
      <div class="line">
        <b>仅本人可见 · {{ shelf.items.length }} / 20</b
        ><small>保存本版看板的筛选路径和联动模式，打开时重新计算。</small>
      </div>
      <fieldset :disabled="busy">
        <form
          v-if="editing !== undefined"
          @submit.prevent="save"
          @keydown.esc="reset"
        >
          <strong>{{ selected ? "重命名视图" : "保存当前视图" }}</strong>
          <p>
            {{ selected ? describe(selected.path, selected.mode) : current }}
          </p>
          <div class="line">
            <input
              ref="input"
              aria-label="视图名称"
              v-model="title"
              maxlength="30"
              placeholder="例如，上海重点库存"
              :aria-invalid="conflict"
            />
            <label v-if="!editing"
              ><input type="checkbox" v-model="pinned" />默认打开此视图</label
            >
            <button
              type="submit"
              class="primary"
              :disabled="!title.trim() || conflict"
            >
              {{ editing ? "确认名称" : "保存视图" }}
            </button>
            <button type="button" @click="reset">取消</button>
          </div>
          <small role="alert" v-if="conflict">已有同名视图，请更换名称。</small>
        </form>
        <small v-if="!shelf.items.length && editing === undefined"
          >选择全局筛选条件，或点击图表联动，然后保存常用视图。</small
        >
        <div class="items">
          <article v-for="v in shelf.items" :key="v.key" class="line">
            <div class="detail">
              <div class="line">
                <strong>{{ v.title }}</strong
                ><small class="mark" v-if="v.key === shelf.pinned"
                  ><Star :size="12" />默认</small
                ><small v-if="v.key === active?.key">当前</small>
              </div>
              <small
                >{{ v.mode === "mutual" ? "双向筛选" : "逐级联动" }} ·
                {{ describe(v.path, v.mode) }}</small
              >
            </div>
            <div class="actions">
              <button
                :disabled="sameView(v, path, mode)"
                @click="emit('apply', v)"
              >
                应用视图
              </button>
              <button
                class="link"
                @click="
                  emit('edit', {
                    action: 'pin',
                    key: v.key,
                    pinned: v.key !== shelf.pinned,
                  })
                "
              >
                {{ v.key === shelf.pinned ? "取消默认" : "设为默认" }}
              </button>
              <button
                class="link"
                :disabled="!path.length || sameView(v, path, mode)"
                @click="replace(v)"
              >
                用当前筛选更新
              </button>
              <button class="link" @click="begin(v)">重命名</button>
              <button class="link danger" @click="remove(v)">删除视图</button>
            </div>
          </article>
        </div>
      </fieldset>
    </div>
  </div>
</template>
<style scoped>
.views {
  padding-bottom: 12px;
  margin-bottom: 14px;
  border-bottom: 1px solid var(--edge);
  min-width: 0;
}
.line,
.actions,
.mark,
label {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.views .open {
  padding: 4px 0;
  background: none;
  border: 0;
  font-weight: 600;
}
.open span,
.mark {
  background: var(--tint);
  color: var(--green);
  padding: 2px 7px;
  border-radius: 5px;
}
.active {
  font-size: 14px;
  color: var(--green);
  font-weight: 600;
}
.actions {
  margin-left: auto;
  gap: 6px;
}
.views button {
  padding: 6px 9px;
  min-height: 32px;
  font-size: 13px;
}
.detail {
  flex: 1 1 220px;
  min-width: 0;
}
.drawer {
  margin-top: 10px;
  font-size: 14px;
}
.drawer fieldset {
  margin-top: 10px;
}
.drawer form {
  background: var(--bg);
  padding: 14px;
  border-radius: 8px;
}
.drawer form p {
  margin: 6px 0 10px;
}
.drawer input {
  margin: 0;
  width: min(260px, 100%);
}
.drawer input[type="checkbox"] {
  width: 16px;
  min-height: 16px;
  accent-color: var(--green);
}
.items {
  max-height: 330px;
  overflow: auto;
}
article {
  padding: 12px 0;
  border-bottom: 1px solid var(--edge);
}
article:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}
.detail .line {
  margin-bottom: 4px;
}
.views .danger,
.views [role="alert"] {
  color: #bb3434;
}
@media (max-width: 700px) {
  .actions {
    margin-left: 0;
    gap: 4px;
  }
  .views button {
    padding: 5px 6px;
  }
  .items {
    max-height: 420px;
  }
  .drawer input {
    width: 100%;
  }
}
</style>
