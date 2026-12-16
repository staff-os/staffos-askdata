
package io.staffos.askdata;

import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Spec;
import java.util.List;
import java.util.Map;

/** 服务端按业务名比较两版实际绑定。来源表的位置和浏览器提供的匹配建议都不作为迁移依据。 */
final class DatasetTransfer {
	private DatasetTransfer() {
	}

	static Review compare(Spec old, DatasetSchema baseline, Spec spec, DatasetRelations graph, DatasetSchema schema) {
		if (old == null) {
			return null;
		}
		var prior = new DatasetRelations(old);
		var before = List.copyOf(prior.sources().keySet());
		var after = List.copyOf(graph.sources().keySet());
		var previous = old.fields().stream().map(f -> binding(f, prior, baseline)).toList();
		var current = spec.fields().stream().map(f -> binding(f, graph, schema)).toList();
		boolean replaced = !before.containsAll(after) && !after.containsAll(before);
		boolean moved = previous.stream().anyMatch(a -> current.stream().anyMatch(b -> a.label().equals(b.label()) && !a.source().equals(b.source())));
		if (!replaced && !moved && old.main().source().equals(spec.main().source())) {
			return null;
		}
		return new Review(before, after, previous, current);
	}

	private static Binding binding(Field field, DatasetRelations graph, DatasetSchema schema) {
		String id = graph.origin(field);
		String type = schema == null ? null : schema.types().getOrDefault(id, Map.of()).get(field.column());
		return new Binding(field.label(), id, field.column(), type, field.role(), field.op());
	}

	record Review(List<String> before, List<String> after, List<Binding> previous, List<Binding> current) {
	}

	record Binding(String label, String source, String column, String type, String role, String op) {
	}
}
