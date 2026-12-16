package io.staffos.askdata;

import io.staffos.askdata.Connections.Table;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Spec;
import io.staffos.askdata.Datasets.Head;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 发布时的源列类型。与问数快照分开保存，避免透出物理列或改变旧版快照的读写格式。 */
record DatasetSchema(int version, Map<String, Map<String, String>> types) {
	static final String KIND = "datasetSchema";

	static DatasetSchema current(Store store, long tenant, Head head) {
		if (head == null) {
			return null;
		}
		var prior = store.get(tenant, KIND, head.id(), DatasetSchema.class);
		return prior != null && prior.version() == head.version() ? prior : null;
	}

	static Map<String, DatasetSchema> directory(Store store, long tenant, long user, List<Head> owned) {
		Map<String, DatasetSchema> schemas = new TreeMap<>();
		if (!owned.isEmpty()) {
			Map<String, Integer> versions = new TreeMap<>();
			owned.stream().filter(Head::active).forEach(h -> versions.put(h.id(), h.version()));
			store.db.query("SELECT id, content FROM asset WHERE tenant = ? AND kind = ? AND owner_id = ?", row -> {
				String id = row.getString(1);
				if (versions.containsKey(id)) {
					var entry = store.json.readValue(row.getString(2), DatasetSchema.class);
					if (versions.get(id) == entry.version()) {
						schemas.put(id, entry);
					}
				}
			}, tenant, KIND, user);
		}
		return schemas;
	}

	// 只记录实际参与计算、隔离或关联的列。顺序与原表无关，不采集样例值。
	static DatasetSchema capture(Spec spec, DatasetRelations relations, Map<String, Table> tables) {
		var selected = relations.requiredColumns();
		Map<String, Map<String, String>> types = new TreeMap<>();
		tables.forEach((source, table) -> {
			Map<String, String> fields = new TreeMap<>();
			types.put(source, fields);
			for (int i = 0; i < table.columns().size(); i++) {
				var name = table.columns().get(i).name();
				if (selected.get(source).contains(name) || DatasetModel.tenantName(name)) {
					fields.put(name, table.physical().get(i));
				}
			}
		});
		return new DatasetSchema(spec.version() + 1, types);
	}

	List<Change> changes(DatasetSchema previous) {
		List<Change> changes = new ArrayList<>();
		if (previous != null) {
			types.forEach((source, fields) -> {
				var old = previous.types().getOrDefault(source, Map.of());
				fields.forEach((column, type) -> {
					String before = old.get(column);
					if (before != null && !before.equals(type)) {
						changes.add(new Change(source, column, before, type));
					}
				});
			});
		}
		return changes;
	}

	// 以实际表结构为准。源列重新出现时，旧预览的缺列清单也随之失效。
	List<Missing> missing(Spec previous, DatasetSchema baseline, Spec current, DatasetRelations relations, Map<String, Table> tables) {
		List<Missing> result = new ArrayList<>();
		if (previous == null) {
			return result;
		}
		var old = new DatasetRelations(previous);
		for (Field field : previous.fields()) {
			String source = old.origin(field);
			var table = tables.get(source);
			if (table == null || table.columns().stream().anyMatch(c -> c.name().equals(field.column()))) {
				continue;
			}
			var target = current.fields().stream().filter(f -> relations.origin(f).equals(source) && field.label().equals(f.label())).findFirst();
			String before = baseline == null ? null : baseline.types().getOrDefault(source, Map.of()).get(field.column());
			String column = target.map(Field::column).orElse(null);
			String after = column == null ? null : types.get(source).get(column);
			result.add(new Missing(source, field.label(), field.column(), before, column, after));
		}
		return result;
	}

	record Missing(String source, String label, String column, String before, String target, String after) {
	}

	record Change(String source, String column, String before, String after) {
	}
}
