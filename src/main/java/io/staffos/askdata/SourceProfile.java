
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import io.staffos.askdata.Connections.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

final class SourceProfile {
	private SourceProfile() {
	}

	static Report inspect(Table table, List<String> keys) {
		var names = table.columns().stream().map(Connections.Column::name).toList();
		check(new HashSet<>(names).size() == names.size() && names.containsAll(keys), "字段已变更或重名，请重新检查");
		var fields = new ArrayList<Field>();
		for (int i = 0; i < names.size(); i++) {
			var column = table.columns().get(i);
			int nulls = 0;
			int blanks = 0;
			var frequencies = new HashMap<String, Integer>();
			for (var row : table.rows()) {
				String value = row.get(i);
				if (value == null) {
					nulls++;
				} else if (value.isBlank()) {
					blanks++;
				} else {
					frequencies.merge(value.strip(), 1, Integer::sum);
				}
			}
			fields.add(new Field(column.name(), column.type(), column.primary(), nulls, blanks, counts(frequencies, table.rows().size(), nulls + blanks)));
		}
		var indices = keys.stream().map(names::indexOf).toList();
		return new Report(Instant.now(), table.rows().size(), fields, keys.isEmpty() ? null : composite(table, indices));
	}

	private static Counts composite(Table table, List<Integer> indices) {
		// 保留每个字段的边界。任一分量缺失都只计一次，不参与重复组统计。
		var frequencies = new HashMap<List<String>, Integer>();
		int missing = 0;
		for (var row : table.rows()) {
			var tuple = indices.stream().map(row::get).toList();
			if (tuple.stream().anyMatch(v -> v == null || v.isBlank())) {
				missing++;
			} else {
				frequencies.merge(tuple.stream().map(String::strip).toList(), 1, Integer::sum);
			}
		}
		return counts(frequencies, table.rows().size(), missing);
	}

	private static Counts counts(HashMap<?, Integer> frequencies, int rows, int missing) {
		int distinct = frequencies.size();
		int singletons = (int) frequencies.values().stream().filter(n -> n == 1).count();
		return new Counts(missing, distinct, singletons, distinct - singletons, rows - missing - distinct, rows > 0 && rows == distinct);
	}

	record Request(String source, Integer revision, String file, List<String> keys, String ref, String object, DirectConnections.Draft direct) {
		List<String> validate() {
			check(source != null && !source.isBlank() && revision != null && ref == null && object == null && direct == null, "请使用已保存的连接和版本");
			check(keys == null || keys.size() <= 4 && keys.stream().allMatch(k -> k != null && !k.isBlank()) && new HashSet<>(keys).size() == keys.size(),
				"请选择最多四个不同的字段");
			return keys == null ? List.of() : keys;
		}
	}

	record Counts(int missing, int distinct, int singletons, int duplicateGroups, int extra, boolean candidate) {
	}

	record Field(String name, String type, boolean primary, int nulls, int blanks, Counts counts) {
	}

	record Report(Instant checkedAt, int rows, List<Field> fields, Counts key) {
	}
}
