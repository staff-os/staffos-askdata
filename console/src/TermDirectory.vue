<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  Folder,
  FolderOpen,
  FolderInput,
  Layers,
  ArrowRight,
} from "lucide-vue-next";
import { directory, relocation } from "./termDomains";
import type { Term } from "./vocabulary";

const props = defineProps<{ rows: Term[]; branch: string; editing: boolean }>();
const emit = defineEmits<{
  select: [path: string];
  apply: [rows: Term[], path: string];
}>();
const paths = computed(() => directory(props.rows));
const panel = ref<HTMLDialogElement>();
const target = ref("");
const confirmed = ref(false);
const plan = computed(() => relocation(props.rows, props.branch, target.value));
const ready = computed(
  () => !plan.value.error && (!plan.value.merge || confirmed.value),
);
watch(target, () => {
  confirmed.value = false;
});
function start() {
  target.value = props.branch;
  confirmed.value = false;
  panel.value?.showModal();
}
function apply() {
  if (!ready.value || !props.editing) return;
  const next = props.rows.slice();
  for (const { i, to } of plan.value.moves)
    next[i] = { ...next[i], domain: to };
  panel.value?.close();
  emit("apply", next, target.value);
}
</script>
<template>
  <div v-if="paths.length" class="directory">
    <div class="branches" role="group" aria-label="词典目录">
      <button :aria-pressed="!branch" @click="emit('select', '')">
        <Layers :size="15" />全部业务域<small>{{ rows.length }}</small>
      </button>
      <button
        v-for="p in paths"
        :key="p.path"
        :aria-pressed="branch === p.path"
        :aria-label="'查看业务域 ' + p.path"
        :title="p.path"
        :style="{ paddingLeft: 10 + (p.levels.length - 1) * 17 + 'px' }"
        @click="emit('select', p.path)"
      >
        <component
          :is="branch === p.path ? FolderOpen : Folder"
          :size="15"
        /><span>{{ p.levels.at(-1) }}</span
        ><small>{{ p.count }}</small>
      </button>
    </div>
    <datalist id="term-paths">
      <option v-for="p in paths" :key="p.path" :value="p.path" />
    </datalist>
    <button class="move" v-if="editing && branch" @click="start">
      <FolderInput :size="15" />调整业务域
    </button>
    <dialog ref="panel" aria-labelledby="move-title">
      <h2 id="move-title">调整业务域</h2>
      <p>
        将「{{ branch }}」及下级的全部
        {{ plan.moves.length }} 条术语移到新路径，包含搜索隐藏的术语。
      </p>
      <label
        >目标业务域<input
          v-model="target"
          list="term-paths"
          maxlength="74"
          placeholder="如 运营/库存"
          autofocus
      /></label>
      <p v-if="plan.error" class="issue" role="status">{{ plan.error }}</p>
      <template v-else>
        <ul>
          <li v-for="m in plan.moves" :key="m.i">
            <b>{{ m.name || "未命名术语" }}</b
            ><span>{{ m.from }}</span
            ><ArrowRight :size="14" /><span>{{ m.to }}</span>
          </li>
        </ul>
        <label class="merge" v-if="plan.merge"
          ><input
            type="checkbox"
            v-model="confirmed"
          />确认合并到已有业务域，保留原有术语</label
        >
      </template>
      <small>仅修改编辑区。重新试问并通过复核后生效。</small>
      <footer>
        <button @click="panel?.close()">取消</button
        ><button class="primary" :disabled="!ready" @click="apply">
          应用调整
        </button>
      </footer>
    </dialog>
  </div>
</template>
<style scoped>
.directory {
  margin-bottom: 14px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--edge);
}
.directory .branches {
  display: grid;
  gap: 2px;
  max-height: 205px;
  overflow: auto;
}
.directory .branches button {
  padding: 8px 10px;
  min-width: 0;
  white-space: normal;
  text-align: left;
  overflow-wrap: anywhere;
  border: 0;
  justify-content: flex-start;
  background: transparent;
}
.directory .branches button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
.directory .branches svg {
  flex-shrink: 0;
}
.branches small {
  margin-left: auto;
  font-variant-numeric: tabular-nums;
}
.move {
  margin-top: 8px;
  width: 100%;
}
dialog {
  width: min(570px, 92vw);
  padding: 24px;
  border: 1px solid var(--edge);
  border-radius: 14px;
  color: inherit;
  overflow-wrap: anywhere;
  max-height: 90dvh;
}
dialog::backdrop {
  background: rgb(16 34 62 / 38%);
}
dialog p {
  margin: 12px 0;
  line-height: 1.7;
}
ul {
  padding: 0;
  list-style: none;
  max-height: 34dvh;
  overflow: auto;
}
li {
  display: grid;
  grid-template-columns: 1fr 1.4fr auto 1.4fr;
  gap: 8px;
  align-items: center;
  padding: 10px 0;
  border-bottom: 1px solid var(--edge);
}
li span:last-child {
  color: var(--green);
}
.directory .merge,
footer {
  display: flex;
  align-items: center;
  gap: 8px;
}
.merge {
  margin: 12px 0;
}
.directory .merge input {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
}
.issue {
  color: #a54a08;
}
footer {
  margin-top: 18px;
  justify-content: flex-end;
}
@media (max-width: 550px) {
  dialog {
    padding: 16px;
  }
  li {
    grid-template-columns: 1fr auto 1fr;
  }
  li b {
    grid-column: 1/-1;
  }
}
</style>
