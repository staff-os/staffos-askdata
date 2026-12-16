<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import {
  Folder,
  FolderOpen,
  LibraryBig,
  Search,
  Plus,
  ChevronRight,
  BookOpen,
  RefreshCw,
} from "lucide-vue-next";
import { api, allowed, run, loadPage, busy, type Catalog } from "./api";
import {
  type Book,
  type Entry,
  basics,
  blank,
  tree,
  matches,
} from "./semantics/book";
import TermSheet from "./semantics/TermSheet.vue";
import TermEditor from "./semantics/TermEditor.vue";
import "./semantics/terms.css";
const props = defineProps<{ cat: Catalog; refresh: () => Promise<void> }>();
const book = ref<Book>(),
  domain = ref(""),
  query = ref(""),
  stage = ref("已发布"),
  selected = ref(""),
  revision = ref(0);
const editing = ref<Entry>(),
  form = ref<InstanceType<typeof TermEditor>>();
defineExpose({ canLeave: () => form.value?.canLeave() ?? true });
const editor = computed(
  () =>
    !!book.value?.manager &&
    allowed(props.cat, "definition:edit") &&
    !!props.cat.active,
);
const live = computed(() => [
  ...(book.value?.active || []).filter((v) => v.rule.operation === "alias"),
  ...basics(props.cat),
]);
const versions = computed(() =>
  (book.value?.versions || []).filter((v) => v.rule.operation === "alias"),
);
const drafts = computed<Entry[]>(() =>
  (book.value?.drafts || []).map((d) => ({
    id: "draft-" + d.rule.key,
    rule: d.rule,
    submitted: d.saved,
    state: "草稿",
    version: 0,
  })),
);
const entries = computed(() => [
  ...live.value,
  ...versions.value,
  ...drafts.value,
]);
const groups = computed<Record<string, Entry[]>>(() => ({
  已发布: live.value,
  草稿: drafts.value,
  待复核: versions.value.filter((v) => v.state === "待复核"),
  已退回: versions.value.filter((v) => v.state === "已退回"),
  绑定停用: versions.value.filter((v) => book.value?.blocked.includes(v.id)),
  历史版本: versions.value.filter((v) => v.state === "已发布"),
}));
const scope = computed(() => groups.value[stage.value] || []);
const folders = computed(() => tree(scope.value));
const list = computed(() =>
  scope.value.filter((v) => matches(v.rule, domain.value, query.value)),
);
const item = computed(
  () => list.value.find((v) => v.id === selected.value) || list.value[0],
);
function switchTo(tab: string, id = "") {
  stage.value = tab;
  domain.value = "";
  query.value = "";
  selected.value = id;
}
async function load() {
  book.value = await api<Book>("definitions?workspace=true");
  if (!book.value.manager) switchTo("已发布");
  revision.value++;
}
async function saved(tab: string, id: string) {
  editing.value = undefined;
  await props.refresh();
  await load();
  switchTo(tab, id);
  window.scrollTo(0, 0);
}
function edit(copy = false, entry?: Entry) {
  if (entry && !copy) editing.value = entry;
  else {
    const rule = entry
      ? {
          ...entry.rule,
          key: "",
          name: "",
          aliases: [],
          example: "",
          owner: "",
        }
      : blank(domain.value);
    editing.value = { id: "new", state: "新建", rule, version: 0 };
  }
  window.scrollTo(0, 0);
}
function select(id: string) {
  selected.value = id;
  if (window.innerWidth < 980)
    requestAnimationFrame(() =>
      document.querySelector(".tm-sheet")?.scrollIntoView({ block: "start" }),
    );
}
onMounted(() => loadPage(load));
</script>
<template>
  <div class="terms">
    <TermEditor
      v-if="editing && book"
      ref="form"
      :initial="editing"
      :cat="cat"
      :book="book"
      :entries="entries"
      :saved="saved"
      @close="editing = undefined"
    />
    <template v-else>
      <div class="title">
        <div>
          <h1>业务语义</h1>
          <p>管理业务术语、同义词和问数口径</p>
        </div>
        <div class="tm-actions">
          <button
            aria-label="刷新术语目录"
            :disabled="busy"
            @click="
              run(async () => {
                await refresh();
                await load();
              })
            "
          >
            <RefreshCw :size="16" />
          </button>
          <button
            v-if="editor"
            class="primary"
            :disabled="busy"
            @click="edit()"
          >
            <Plus :size="17" />新建术语
          </button>
        </div>
      </div>
      <p v-if="!cat.active">
        请先在数据连接中发布首批销售流水，之后可试算并提交术语。
      </p>
      <template v-if="book">
        <div class="tm-tabs" v-if="book.manager">
          <button
            v-for="(items, tab) in groups"
            :key="tab"
            :aria-pressed="stage === tab"
            @click="switchTo(tab)"
            :disabled="busy"
          >
            {{ tab }} <small>{{ items.length }}</small>
          </button>
        </div>
        <div class="tm-layout">
          <aside class="tm-tree">
            <h3><LibraryBig :size="17" />业务域</h3>
            <button :class="{ active: !domain }" @click="domain = ''">
              <FolderOpen :size="16" />全部业务域
              <small>{{ scope.length }}</small>
            </button>
            <button
              v-for="[path, count] of folders"
              :key="path"
              :title="path"
              :class="{ active: domain === path }"
              :style="{
                paddingLeft: 10 + 16 * (path.split('/').length - 1) + 'px',
              }"
              @click="domain = path"
            >
              <component
                :is="domain === path ? FolderOpen : Folder"
                :size="16"
              />{{ path.split("/").at(-1) }} <small>{{ count }}</small>
            </button>
          </aside>
          <div class="tm-list">
            <div class="tm-search">
              <Search :size="16" /><input
                type="search"
                aria-label="搜索术语"
                placeholder="名称、同义词或编码"
                v-model.trim="query"
              />
            </div>
            <button
              v-for="v in list"
              :key="v.id"
              :aria-pressed="item.id === v.id"
              :disabled="busy"
              @click="select(v.id)"
            >
              <span
                >{{ v.rule.name }}
                <small v-if="v.version">v{{ v.version }}</small
                ><small
                  >{{ v.rule.domain || "未分配" }} ·
                  {{ v.rule.owner || "未指定" }}</small
                ></span
              >
              <ChevronRight :size="16" />
            </button>
            <p v-if="!list.length">没有匹配的术语</p>
          </div>
          <TermSheet
            v-if="item"
            :key="revision + item.id"
            :item="item"
            :cat="cat"
            :book="book"
            :editor="editor"
            :saved="saved"
            @edit="edit($event, item)"
          />
          <div v-else class="tm-empty">
            <BookOpen :size="35" />
            <h2>
              {{ scope.length ? "找不到匹配项" : "暂无" + stage + "记录" }}
            </h2>
            <button class="link" @click="switchTo('已发布')">
              查看全部已发布术语
            </button>
          </div>
        </div>
      </template>
    </template>
  </div>
</template>
