<script setup lang="ts">
import { changes, type Term } from "./model";
import type { Catalog } from "../api";
defineProps<{ rule: Term; before: Term; cat: Catalog }>();
</script>
<template>
  <div class="mx-diff">
    <b>与当前发布版对比</b>
    <div v-for="x of changes(rule, before, cat)" :key="x.label">
      <small>{{ x.label }}</small> <del>{{ x.from || "空" }}</del> →
      {{ x.to || "空" }}
    </div>
    <p v-if="!changes(rule, before, cat).length">
      定义相同，请核对依赖版本与批次。
    </p>
  </div>
</template>
