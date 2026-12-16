<script setup lang="ts">
import { computed } from "vue";
import { differences, type Term } from "./book";
const props = defineProps<{ rule: Term; before?: Term }>();
const changes = computed(() => differences(props.rule, props.before));
</script>
<template>
  <div class="tm-diff" v-if="before">
    <h3>与发布版对比 · {{ changes.length }} 项变化</h3>
    <div v-for="item in changes" :key="item.label">
      <small>{{ item.label }}</small
      ><del>{{ item.from }}</del> → <b>{{ item.to }}</b>
    </div>
  </div>
</template>
