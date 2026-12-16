package io.staffos.askdata;

import io.staffos.askdata.DatasetRelations.Link;
import io.staffos.askdata.DatasetRelations.Match;
import io.staffos.askdata.DatasetRelations.Pair;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.SourceController.Source;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 词典所有者的核对视图。来源按发布版本留档，连接状态按读取时的配置核对。 */
record DatasetLineage(int version, String digest, Instant time, int rows, int groups, List<Origin> sources, List<Node> fields) {
	static final String KIND = "datasetOrigins";

	static DatasetLineage describe(Store store, long tenant, Head head) {
		var spec = head.spec();
		var relations = new DatasetRelations(spec);
		var schema = DatasetSchema.current(store, tenant, head);
		var fields = new ArrayList<Node>();
		for (var field : spec.fields()) {
			String source = relations.origin(field);
			String type = schema == null ? null : schema.types().getOrDefault(source, Map.of()).get(field.column());
			fields.add(new Node(field.label(), field.role(), field.op(), source, field.column(), type, null, List.of()));
		}
		if (spec.calculations() != null && !spec.calculations().isEmpty()) {
			var dependencies = new CalculatedRows(spec, relations).dependencies();
			for (var calc : spec.calculations()) {
				fields.add(new Node(calc.label(), calc.role(), calc.op(), null, null, null, calc.formula(), dependencies.get(calc.label())));
			}
		}
		var origins = store.get(tenant, KIND, head.id() + ":" + head.version(), Origins.class);
		var sources = new ArrayList<Origin>();
		var summary = head.summary();
		for (var ref : relations.sources().values()) {
			String id = ref.source();
			var current = store.get(tenant, "source", id, Source.class);
			var identity = origins == null ? null : origins.items().get(id);
			boolean frozen = identity != null;
			if (!frozen && current != null && current.revision() == ref.revision()) {
				identity = Identity.of(current);
			}
			Link link = relations.links().stream().filter(l -> l.table().source().equals(id)).findFirst().orElse(null);
			Match match = summary.matches() == null ? null : summary.matches().stream().filter(m -> m.source().equals(id)).findFirst().orElse(null);
			sources.add(new Origin(id, identity, frozen, ref.revision(), current == null ? null : current.revision(), current != null && current.paused(),
				link == null ? null : link.parent(), link == null ? List.of() : link.pairs(), link != null && link.strict(), match));
		}
		return new DatasetLineage(head.version(), head.digest(), head.time(), summary.rows(), summary.groups(), sources, fields);
	}

	record Identity(String name, String object) {
		static Identity of(Source source) {
			return new Identity(source.name(), "csv".equals(source.ref()) ? "CSV" : source.object());
		}
	}

	record Origins(Map<String, Identity> items) {
	}

	record Origin(String id, Identity identity, boolean frozen, int revision, Integer currentRevision, boolean paused, String parent, List<Pair> pairs, boolean strict, Match match) {
	}

	record Node(String label, String role, String op, String source, String column, String type, String formula, List<String> dependencies) {
	}
}
