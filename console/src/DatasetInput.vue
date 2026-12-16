<script setup lang="ts">
import { computed, nextTick } from "vue";
import { Database, FileText } from "lucide-vue-next";
import LocalFile from "./sources/LocalFile.vue";
import { api, run } from "./api";
import type { Column, Source } from "./sources/model";
import {
  eligible,
  initializeSide,
  tenantColumn,
  type InputSide,
} from "./datasets";
const props = defineProps<{
  label: string;
  sources: Source[];
}>();
const side = defineModel<InputSide>({ required: true });
const current = computed(() =>
  props.sources.find((s) => s.id === side.value.ref.source),
);
async function inspect() {
  const s = current.value;
  if (!s) return;
  const v = side.value;
  v.columns = [];
  if (s.ref === "csv" && !v.file) return;
  v.columns = await api<Column[]>("sources/metadata?withTypes=true", {
    ref: s.ref,
    object: s.object,
    file: v.file,
  });
  const tenant = v.columns.find((c) => tenantColumn(c.name));
  if (tenant) {
    v.ref.tenant = tenant.name;
    v.ref.dedicated = false;
  }
  if (!eligible(v).some((c) => c.name === v.ref.key)) v.ref.key = "";
}
defineExpose({ inspect });
function choose(e: Event) {
  const s = props.sources.find(
    (v) => v.id === (e.target as HTMLSelectElement).value,
  );
  if (!s) return;
  side.value = initializeSide(s);
  if (s.ref !== "csv")
    run(async () => {
      await nextTick();
      await inspect();
    });
}
async function receive(data: string, filename: string) {
  const v = side.value;
  v.file = data || undefined;
  v.columns = [];
  v.filename = filename;
  if (data) await inspect();
}
</script>
<template>
  <div class="relation">
    <h3>
      <component
        :is="current?.ref === 'csv' ? FileText : Database"
        :size="17"
      />{{ label }}
      <small v-if="side.columns.length">{{ side.columns.length }} 列</small>
    </h3>
    <label
      >数据连接<select
        :aria-label="label + '连接'"
        :value="side.ref.source"
        @change="choose"
      >
        <option disabled value="">选择已保存的连接</option>
        <option
          v-for="s in sources.filter((v) => !v.paused)"
          :key="s.id"
          :value="s.id"
        >
          {{ s.name }} · {{ s.object || "本地文件" }}
        </option>
      </select></label
    >
    <p v-if="current?.paused" class="warning">
      连接已暂停，请恢复连接或更换来源。
    </p>
    <LocalFile
      v-else-if="current?.ref === 'csv'"
      compact
      :key="current.id"
      :label="label + '文件'"
      :current="side.filename"
      :receive="receive"
    />
    <button
      v-else-if="current"
      class="link"
      type="button"
      @click="run(inspect)"
    >
      重新探查字段
    </button>
    <template v-if="side.columns.length">
      <label
        >租户列<select
          v-model="side.ref.tenant"
          :aria-label="label + '租户列'"
          @change="side.ref.dedicated = false"
        >
          <option
            v-if="!side.columns.some((c) => tenantColumn(c.name))"
            value=""
          >
            未设置
          </option>
          <option v-for="c in side.columns" :key="c.name" :value="c.name">
            {{ c.name }}
          </option>
        </select></label
      >
      <label class="inline" v-if="!side.ref.tenant"
        ><input type="checkbox" v-model="side.ref.dedicated" />我确认{{
          label
        }}只包含本租户授权数据</label
      >
    </template>
  </div>
</template>
