<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import {
  Plus,
  RefreshCw,
  Search,
  ArrowDownUp,
  ChevronLeft,
  ChevronRight,
  Database,
  ArrowRight,
  CircleCheck,
  X,
  FilterX,
  PlugZap,
  ShieldCheck,
  Activity,
  FolderOpen,
  FolderInput,
  ChevronsUpDown,
} from "lucide-vue-next";
import { api, allowed, busy, error, run, loadPage, type Catalog } from "./api";
import {
  byOwner,
  propertyText,
  ownerName,
  type Ownership,
} from "./sources/properties";
import FolderPanel from "./sources/FolderPanel.vue";
import {
  all,
  directory,
  empty,
  selectPage,
  type Folders,
} from "./sources/folders";
import SourceDiagnosis from "./sources/SourceDiagnosis.vue";
import { mergeResult } from "./sources/diagnosis";
import SourceIcon from "./sources/SourceIcon.vue";
import SourceEditor from "./sources/SourceEditor.vue";
import RenewCredentials from "./sources/RenewCredentials.vue";
import BatchTables from "./sources/BatchTables.vue";
import SourceDetail from "./sources/SourceDetail.vue";
import {
  engines,
  typeName,
  status,
  time,
  frequency,
  engine,
  events,
  type Directory,
  type Runs,
  type Source,
  type Version,
} from "./sources/model";
import "./sources/center.css";
import { usageNotice } from "./sources/impact";
const props = defineProps<{ cat: Catalog; refresh: () => Promise<void> }>();
defineEmits<{ ask: []; dataset: [v: import("./datasets").Launch] }>();
const can = (key: string) => allowed(props.cat, "source:" + key);
const dir = ref<Directory>(),
  runs = ref<Runs>(),
  detail = ref<Source>(),
  diagnosing = ref(false),
  renew = ref<Source>(),
  renewal = ref<InstanceType<typeof RenewCredentials>>(),
  batch = ref<Source>(),
  picker = ref<InstanceType<typeof BatchTables>>(),
  review = ref<Version>(),
  editing = ref<Source | null>(),
  editor = ref<InstanceType<typeof SourceEditor>>();
const q = ref(""),
  ownership = ref<Ownership>(""),
  filter = ref(""),
  kind = ref(""),
  ascending = ref<boolean>(),
  page = ref(1);
const confirmBox = ref<HTMLDialogElement>(),
  pending = ref<{
    title: string;
    message: string;
    button: string;
    apply: () => Promise<void>;
  }>();
const folderPanel = ref<InstanceType<typeof FolderPanel>>();
const scope = ref(all),
  selected = ref<string[]>([]);
const tree = computed(() => dir.value?.folders ?? empty);
const folders = computed(() => directory(tree.value, dir.value?.sources ?? []));
const category = computed(
  () =>
    folders.value.options.find((f) => f.id === scope.value) ??
    folders.value.options[0],
);
const chosen = computed(
  () => dir.value?.sources.filter((s) => selected.value.includes(s.id)) ?? [],
);
function updated(tree: Folders) {
  if (dir.value) dir.value.folders = tree;
  if (
    scope.value !== all &&
    scope.value &&
    !tree.items.some((f) => f.id === scope.value)
  )
    scope.value = all;
}
function browse(id: string) {
  if (selected.value.length) clear();
  scope.value = id;
  selected.value = [];
  page.value = 1;
}
const rows = computed(() => {
  const data = dir.value;
  if (!data) return [];
  return data.sources.map((s) => {
    const k = engine(s, data),
      ref = data.connections.find((c) => c.ref === s.ref);
    return {
      s,
      k,
      location: ref?.endpoint
        ? ref.endpoint.host +
          ":" +
          ref.endpoint.port +
          " / " +
          ref.endpoint.database
        : s.ref,
      state: status(s, runs.value),
      object:
        s.ref === "csv"
          ? "本地上传"
          : [ref?.schema, s.object].filter(Boolean).join("."),
      last: runs.value?.latest?.find((r) => r.source_id === s.id),
      active: runs.value?.active?.source === s.id,
    };
  });
});
const matches = computed(() => {
  const text = q.value.trim().toLowerCase();
  const values = rows.value.filter(
    ({ s, k, object, state, location }) =>
      folders.value.contains(scope.value, tree.value.assigned[s.id]) &&
      (!kind.value || kind.value === k) &&
      (!filter.value || state === filter.value) &&
      byOwner(dir.value?.properties?.[s.id], ownership.value) &&
      [
        s.name,
        location,
        object,
        typeName(k),
        propertyText(dir.value?.properties?.[s.id]),
      ].some((x) => x.toLowerCase().includes(text)),
  );
  if (ascending.value !== undefined)
    values.sort(
      (a, b) =>
        a.s.name.localeCompare(b.s.name, "zh-CN") * (ascending.value ? 1 : -1),
    );
  return values;
});
const perPage = 10;
const pages = computed(() =>
  Math.max(1, Math.ceil(matches.value.length / perPage)),
);
const visible = computed(() =>
  matches.value.slice((page.value - 1) * perPage, page.value * perPage),
);
const pageIds = computed(() => visible.value.map((r) => r.s.id));
const pageChecked = computed(
  () => pageIds.value.filter((id) => selected.value.includes(id)).length,
);
watch([q, kind, ownership, filter, scope], () => (selected.value = []));
const current = computed(() => rows.value.find((r) => r.active)?.s);
watch([q, kind, ownership, filter, ascending, scope], () => (page.value = 1));
watch(pages, (v) => (page.value = Math.min(page.value, v)));
function clear() {
  scope.value = all;
  q.value = "";
  kind.value = "";
  filter.value = "";
  ownership.value = "";
}
async function load() {
  const data = await api<Directory>("sources");
  const log = can("history") ? await api<Runs>("sync-runs") : undefined;
  // 同步替换详情和目录，避免属性版本变化时用上一次的连接名称重建详情。
  if (detail.value) {
    const id = detail.value.id;
    detail.value = data.sources.find((item) => item.id === id);
  }
  dir.value = data;
  selected.value = [];
  updated(data.folders ?? empty);
  runs.value = log;
}
async function reload() {
  await props.refresh();
  await load();
}
onMounted(() => loadPage(load));
function top() {
  error.value = "";
  window.scrollTo(0, 0);
}
function back() {
  diagnosing.value = false;
  renew.value = undefined;
  batch.value = undefined;
  detail.value = undefined;
  review.value = undefined;
  editing.value = undefined;
  top();
}
function open(s: Source) {
  detail.value = s;
  top();
}
function leaveBatch(next?: Source) {
  run(async () => {
    await load();
    const target = dir.value?.sources.find((item) => item.id === next?.id);
    back();
    clear();
    page.value = 1;
    if (target) open(target);
  });
}
function edit(s: Source | null, item?: Version) {
  review.value = item;
  editing.value = s;
  top();
}
function canLeave() {
  return (
    renewal.value?.canLeave() ??
    picker.value?.canLeave() ??
    editor.value?.canLeave() ??
    true
  );
}
defineExpose({ canLeave });
async function saved(published: boolean) {
  await reload();
  back();
  clear();
  page.value = 1;
  if (published) ascending.value = undefined;
}
function request(
  title: string,
  message: string,
  button: string,
  apply: () => Promise<void>,
) {
  pending.value = { title, message, button, apply };
  confirmBox.value?.showModal();
}
function change(s: Source, remove = false) {
  const action = remove ? "删除" : s.paused ? "恢复" : "暂停";
  const msg = remove
    ? "删除后此连接及其待发布批次将失效。源库和文件不受影响。"
    : s.paused
      ? "恢复后可重新接入。设置了定时复核的连接需要重新发布才会恢复排期。"
      : "暂停后将停止复核，映射草稿和未发布的候选会失效。已发布数据和历史看板仍可使用。";
  request(
    action + "「" + s.name + "」？",
    msg +
      (!remove && !s.paused && dir.value ? usageNotice(dir.value, s.id) : ""),
    action + "连接",
    async () => {
      await api("sources", {
        ...s,
        action: remove ? "delete" : "save",
        propertyToken: dir.value?.properties?.[s.id]?.token,
        impactStamp: dir.value?.usage?.[s.id]?.stamp ?? "none",
        paused: !s.paused,
      });
      await load();
      back();
    },
  );
}
function rollback(v: Version) {
  request(
    "回退至 " + v.batch + "？",
    "新的问数将使用这个批次。当前使用 " +
      (props.cat.active?.batch || "尚未发布") +
      "，历史看板仍保留原批次。",
    "确认回退",
    async () => {
      await api("datasets/publish", { id: v.id, rollback: true });
      await saved(true);
    },
  );
}
function approve() {
  const item = pending.value;
  if (!item) return;
  confirmBox.value?.close();
  run(item.apply, item.button + "成功");
}
</script>
<template>
  <div class="dc">
    <template v-if="dir">
      <SourceEditor
        @dataset="$emit('dataset', $event)"
        v-if="editing !== undefined"
        ref="editor"
        :cat="cat"
        :initial="editing"
        :review="review"
        :dir="dir"
        :runs="runs"
        :saved="saved"
        @close="
          back();
          run(load);
        "
      />
      <SourceDiagnosis
        v-else-if="diagnosing"
        :dir="dir"
        @checked="mergeResult(dir, $event)"
        @leave="leaveBatch"
      />
      <BatchTables
        v-else-if="batch"
        ref="picker"
        :source="batch"
        :dir="dir"
        @leave="leaveBatch"
      />
      <RenewCredentials
        v-else-if="renew"
        ref="renewal"
        :source="renew"
        :dir="dir"
        @leave="leaveBatch"
      />
      <SourceDetail
        @checked="mergeResult(dir, $event)"
        @credentials="
          renew = detail;
          top();
        "
        @batch="
          batch = detail;
          top();
        "
        @dataset="$emit('dataset', $event)"
        v-else-if="detail"
        :key="detail.id + (dir.properties?.[detail.id]?.token ?? '')"
        @properties="run(load)"
        :source="detail"
        :dir="dir"
        :runs="runs"
        :cat="cat"
        @back="back"
        @edit="edit(detail)"
        @review="edit(detail, $event)"
        @toggle="change(detail)"
        @remove="change(detail, true)"
        @rollback="rollback"
      />
      <template v-else>
        <div class="dc-heading">
          <div>
            <div class="dc-kicker">
              数据管理 <ChevronRight :size="13" /> 数据连接
            </div>
            <h1>数据连接中心</h1>
          </div>
          <div class="dc-actions">
            <button
              @click="run(reload, '连接目录已刷新')"
              :disabled="busy"
              aria-label="刷新目录"
              title="刷新目录"
            >
              <RefreshCw :size="16" />
            </button>
            <button
              v-if="can('test') && dir.sources.some((s) => s.ref !== 'csv')"
              :disabled="busy"
              @click="
                diagnosing = true;
                top();
              "
            >
              <Activity :size="16" />批量诊断
            </button>
            <button
              v-if="can('manage')"
              class="primary"
              :disabled="busy"
              @click="edit(null)"
            >
              <Plus :size="17" />新建连接
            </button>
          </div>
        </div>
        <div v-if="current && runs?.active" class="dc-current">
          <div class="dc-line">
            <CircleCheck :size="18" /><b>当前供数</b
            ><button class="dc-link" @click="open(current)">
              {{ current.name }}</button
            ><code>{{ runs.active.batch }}</code>
          </div>
          <button
            class="dc-link"
            v-if="allowed(cat, 'query:run')"
            @click="$emit('ask')"
          >
            前往问数 <ArrowRight :size="15" />
          </button>
        </div>
        <FolderPanel
          ref="folderPanel"
          :sources="dir.sources"
          :manage="can('manage')"
          :tree="tree"
          :scope="scope"
          :chosen="chosen"
          @updated="updated"
          @filter="browse"
          @refresh="run(load)"
        />
        <section class="dc-card">
          <div class="dc-tools">
            <div class="dc-line">
              <button
                class="folder-entry"
                aria-label="连接目录"
                :title="category.path"
                :disabled="busy"
                @click="folderPanel?.open()"
              >
                <FolderOpen :size="17" /><span>{{ category.path }}</span
                ><small class="dc-count">{{ category.count }}</small
                ><ChevronsUpDown :size="14" />
              </button>
            </div>
            <div v-if="rows.length" class="dc-actions">
              <div class="dc-search">
                <Search :size="16" /><input
                  aria-label="搜索连接"
                  v-model="q"
                  placeholder="搜索名称、说明、负责人或地址"
                /><button
                  v-if="q"
                  class="dc-link"
                  aria-label="清空搜索"
                  @click="q = ''"
                >
                  <X :size="14" />
                </button>
              </div>
              <select aria-label="连接类型" v-model="kind">
                <option value="">所有类型</option>
                <option
                  v-for="(label, k) in { ...engines, csv: '本地文件' }"
                  :key="k"
                  :value="k"
                >
                  {{ label }}
                </option>
              </select>
              <select aria-label="筛选负责人" v-model="ownership">
                <option value="">全部负责人</option>
                <option value="mine">我负责的</option>
                <option value="assigned">已分配</option>
                <option value="vacant">未分配</option>
              </select>
              <select aria-label="连接状态" v-model="filter">
                <option value="">所有状态</option>
                <option
                  v-for="state in [...new Set(rows.map((r) => r.state))]"
                  :key="state"
                >
                  {{ state }}
                </option>
              </select>
              <button
                v-if="q || kind || ownership || filter || scope !== all"
                class="dc-link"
                @click="clear"
              >
                重置
              </button>
            </div>
          </div>
          <div v-if="chosen.length" class="chosen dc-actions">
            <b>已选 {{ chosen.length }} 条</b
            ><button :disabled="busy" @click="folderPanel?.open(true)">
              <FolderInput :size="15" />移动到</button
            ><button class="dc-link" @click="selected = []">清空选择</button
            ><small v-if="chosen.length >= 100">一次最多移动 100 条</small>
          </div>
          <template v-if="visible.length">
            <div class="dc-scroll">
              <table class="dc-table dc-directory">
                <thead>
                  <tr>
                    <th
                      :aria-sort="
                        ascending === undefined
                          ? 'none'
                          : ascending
                            ? 'ascending'
                            : 'descending'
                      "
                    >
                      <div class="dc-line">
                        <input
                          v-if="can('manage')"
                          type="checkbox"
                          aria-label="选择本页连接"
                          :checked="pageChecked === pageIds.length"
                          :indeterminate="
                            pageChecked > 0 && pageChecked < pageIds.length
                          "
                          @change="
                            selected = selectPage(
                              selected,
                              pageIds,
                              ($event.target as HTMLInputElement).checked,
                            )
                          "
                        />
                        <button class="dc-link" @click="ascending = !ascending">
                          连接名称 <ArrowDownUp :size="14" />
                        </button>
                      </div>
                    </th>
                    <th>来源对象</th>
                    <th>状态</th>
                    <th>复核方式</th>
                    <th v-if="runs">最近操作</th>
                    <th>操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr
                    v-for="{
                      s,
                      k,
                      state,
                      object,
                      last,
                      active,
                      location,
                    } in visible"
                    :key="s.id"
                  >
                    <td>
                      <div class="dc-line">
                        <input
                          v-if="can('manage')"
                          type="checkbox"
                          v-model="selected"
                          :value="s.id"
                          :aria-label="'选择连接 ' + s.name"
                          :disabled="
                            selected.length >= 100 && !selected.includes(s.id)
                          "
                        />
                        <SourceIcon :kind="k" />
                        <div>
                          <button class="dc-link dc-name" @click="open(s)">
                            {{ s.name }}</button
                          ><small
                            >{{ typeName(k) }} · v{{ s.revision
                            }}<template v-if="dir.properties?.[s.id]?.assigned">
                              · {{ ownerName(dir.properties[s.id]) }}</template
                            ></small
                          >
                          <small class="folder-path" v-if="tree.items.length">{{
                            folders.title(tree.assigned[s.id])
                          }}</small>
                        </div>
                      </div>
                    </td>
                    <td>
                      {{ object
                      }}<small v-if="k !== 'csv'">{{ location }}</small>
                    </td>
                    <td>
                      <span class="dc-tag" :data-state="state">{{ state }}</span
                      ><small v-if="active">正在供数</small>
                      <small v-if="dir.usage?.[s.id]">已关联数据集</small>
                      <small
                        v-if="
                          dir.mappingDrafts?.some(
                            (item) => item.source === s.id,
                          )
                        "
                        >有映射草稿</small
                      >
                    </td>
                    <td>
                      {{ frequency(s.intervalMinutes)
                      }}<small v-if="s.intervalMinutes && runs">{{
                        runs.upcoming?.[s.id]
                          ? "下次 " + time(runs.upcoming[s.id])
                          : "未排期"
                      }}</small>
                    </td>
                    <td v-if="runs">
                      {{ last ? events[last.status] || last.status : "暂无记录"
                      }}<small v-if="last">{{ time(last.happened) }}</small>
                    </td>
                    <td>
                      <div class="dc-actions">
                        <button class="dc-link" @click="open(s)">详情</button
                        ><button
                          v-if="can('manage') && !s.paused"
                          class="dc-link"
                          @click="edit(s)"
                        >
                          接入数据
                        </button>
                        <button
                          v-if="can('manage') && s.paused"
                          class="dc-link"
                          :disabled="busy"
                          @click="change(s)"
                        >
                          恢复
                        </button>
                      </div>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="dc-pagination">
              <span>共 {{ matches.length }} 条</span>
              <div class="dc-actions">
                <button
                  aria-label="上一页"
                  :disabled="page <= 1"
                  @click="page--"
                >
                  <ChevronLeft :size="16" /></button
                >{{ page }} / {{ pages
                }}<button
                  aria-label="下一页"
                  :disabled="page >= pages"
                  @click="page++"
                >
                  <ChevronRight :size="16" />
                </button>
              </div>
            </div>
          </template>
          <div v-else-if="rows.length" class="dc-empty">
            <FilterX :size="32" />
            <h2>
              {{
                !category.count && scope !== all
                  ? "此目录暂无连接"
                  : "没有匹配的连接"
              }}
            </h2>
            <p v-if="!category.count && scope !== all">
              请在全部连接中勾选需要整理的连接，再选择「移动到」。
            </p>
            <button @click="clear">清空筛选</button>
          </div>
          <div v-else class="dc-empty">
            <Database :size="34" />
            <h2>还没有数据连接</h2>
            <p>选择已登记的只读数据库，或上传 Excel 或 CSV 文件。</p>
            <div v-if="can('manage')" class="dc-actions">
              <button @click="edit(null)">
                <PlugZap :size="16" />选择数据来源
              </button>
            </div>
          </div>
        </section>
        <div class="dc-note">
          <ShieldCheck
            :size="15"
          />数据库仅以只读方式访问。业务状态与连通性分开记录，诊断结果仅代表上次检查。
        </div>
      </template>
    </template>
    <button v-else-if="error" @click="run(load)">重新加载</button>
    <dialog ref="confirmBox" class="dc-modal" aria-labelledby="confirm-title">
      <h2 id="confirm-title">{{ pending?.title }}</h2>
      <p>{{ pending?.message }}</p>
      <div class="dc-actions">
        <button autofocus @click="confirmBox?.close()">取消</button
        ><button class="primary" @click="approve">{{ pending?.button }}</button>
      </div>
    </dialog>
  </div>
</template>
