<script setup lang="ts">
import { facts, type Simulation } from "./policy";
defineProps<{ decision: Simulation["after"] }>();
</script>
<template>
  <p v-if="!decision.effective" class="warning">{{ decision.reason }}</p>
  <template v-else>
    <small v-if="decision.reason !== '允许访问'">{{ decision.reason }}</small>
    <dl>
      <template v-for="(value, k) of facts(decision.effective)" :key="k">
        <dt>{{ k }}</dt>
        <dd>{{ value }}</dd>
      </template>
    </dl>
  </template>
</template>
