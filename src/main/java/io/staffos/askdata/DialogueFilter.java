package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.staffos.askdata.Definitions.Condition;
import java.util.List;
import java.util.stream.Stream;

/** 一个维度的取值集合。保留原单值的存储形状，避免改变历史记录和看板摘要。 */
record DialogueFilter(String field, String value, @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> also,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) Boolean exclude, @JsonInclude(JsonInclude.Include.NON_NULL) String through) {
    DialogueFilter(String field, String value, List<String> also, Boolean exclude) {
        this(field,value,also,exclude,null);
    }

    DialogueFilter(String field, String value) {
        this(field, value, null, false);
    }

    void validate() {
        check(field != null && value != null && !value.isBlank(), "请选择完整的维度和筛选值");
        check(through == null || also == null && !Boolean.TRUE.equals(exclude), "区间不能与多选或排除同时使用");
        if (also != null) {
            check(also.size() < 20, "同一维度最多选择 20 个值");
            check(also.stream().allMatch(v -> v != null && !v.isBlank() && !v.equals(value)) && also.stream().distinct().count() == also.size(),
                "请移除重复或空白的筛选值");
        }
    }

    Stream<String> values() {
        return also == null ? Stream.of(value) : Stream.concat(Stream.of(value), also.stream());
    }

    boolean accepts(String candidate) {
        if (through != null) {
            return candidate != null && value.compareTo(candidate) <= 0 && through.compareTo(candidate) >= 0;
        }
        return Boolean.TRUE.equals(exclude) != (value.equals(candidate) || candidate != null && also != null && also.contains(candidate));
    }

    boolean within(Condition fixed) {
        if(fixed.also()==null){
            return same(fixed);
        }
        if(through!=null || Boolean.TRUE.equals(exclude)){
            return fixed.values().stream().anyMatch(this::accepts);
        }
        return values().allMatch(fixed::includes);
    }

    boolean same(Condition fixed) {
        return fixed.also()==null && through == null && field.equals(fixed.field()) && !Boolean.TRUE.equals(exclude) && (also == null || also.isEmpty()) && value.equals(fixed.value());
    }
}
