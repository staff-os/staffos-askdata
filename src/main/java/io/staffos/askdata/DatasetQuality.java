package io.staffos.askdata;

import static io.staffos.askdata.Store.check;

import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetModel.Spec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** 以待发布的完整快照复核业务粒度。只返回计数，避免在预览中透露新取值。 */
record DatasetQuality(List<String> unique, List<String> required, Window window) {
    static boolean changed(Datasets.Head previous, Spec next) {
        return previous != null && previous.spec().quality() != null && !Objects.equals(previous.spec().quality(), next.quality());
    }

    static Report evaluate(Spec spec, Snapshot data) {
        if (spec.quality() == null) {
            return null;
        }
        return spec.quality().report(spec.outputs(), data);
    }

    private Report report(List<Field> outputs, Snapshot data) {
        var fields = outputs.stream().map(Field::label).toList();
        var dimensions = outputs.stream().filter(f -> !f.numeric()).map(Field::label).toList();
        check(unique != null && unique.size() <= 4 && new HashSet<>(unique).size() == unique.size() && dimensions.containsAll(unique),
            "业务唯一键请选择最多四个不同的输出维度");
        check(required != null && required.size() <= fields.size() && new HashSet<>(required).size() == required.size() && fields.containsAll(required),
            "必填规则请选择不同的输出字段");
        var items = new ArrayList<Item>();
        if (!unique.isEmpty()) {
            items.add(keys(dimensions, data));
        }
        for (var name : required) {
            int index = dimensions.indexOf(name);
            int count = index < 0 ? data.summary().blanks().get(fields.indexOf(name)) : data.groups().stream()
                .filter(g -> blank(g.dimensions().get(index))).mapToInt(DatasetModel.Group::rows).sum();
            items.add(new Item("required", List.of(name), count, 0, 0));
        }
        if (window != null) {
            check(dimensions.contains(window.field()) && window.from() != null && window.through() != null, "请选择日期字段和完整起止范围");
            String role = outputs.get(fields.indexOf(window.field())).role();
            items.add(period(dimensions.indexOf(window.field()),role,data));
        }
        check(!items.isEmpty(), "请设置至少一条发布质量规则");
        return new Report(data.summary().rows(), items, items.stream().allMatch(Item::valid));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private Item keys(List<String> dimensions, Snapshot data) {
        var positions = unique.stream().map(dimensions::indexOf).toList();
        var seen = new HashSet<List<String>>();
        int missing = 0;
        for (var group : data.groups()) {
            var tuple = positions.stream().map(group.dimensions()::get).toList();
            if (tuple.stream().anyMatch(DatasetQuality::blank)) {
                missing += group.rows();
            } else {
                seen.add(tuple);
            }
        }
        // 同组可能包含多条明细，重复行数以非空明细行数减去不同键数计算。
        return new Item("unique", unique, missing, data.summary().rows() - missing - seen.size(), 0);
    }

    private Item period(int index, String role, Snapshot data) {
        var range = new DialogueFilter(window.field(),window.from(),null,false,window.through());
        DialogueDates.validate(role,range);
        int missing = 0;
        int outside = 0;
        for (var group : data.groups()) {
            String value = group.dimensions().get(index);
            if (blank(value)) {
                missing += group.rows();
            } else if (!range.accepts(value)) {
                outside += group.rows();
            }
        }
        return new Item("window",List.of(window.field()),missing,0,outside);
    }

    record Window(String field, String from, String through) {
    }

    record Item(String kind, List<String> fields, int missing, int duplicates, int outside) {
        boolean valid() {
            return missing == 0 && duplicates == 0 && outside == 0;
        }
    }

    record Report(int rows, List<Item> items, boolean passed) {
    }
}
