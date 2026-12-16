
package io.staffos.askdata;

import io.staffos.askdata.Datasets.Answer;
import io.staffos.askdata.Datasets.Row;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.web.server.ResponseStatusException;

/** 同一问题仅重放生效词典。总计、行列汇总、交叉项分别比较，保留空值和未命中组的区别。 */
final class VocabularyImpact {
	private VocabularyImpact() {
	}

	static Report inspect(Vocabulary.Book live, Datasets.Head head, DatasetModel.Snapshot snapshot, String question, Answer candidate) {
		try {
			var parser = new DatasetQuestion(head.spec().outputs(), live.terms());
			var pick = new Datasets.Selection(head.id(), head.version(), "", "", "", "", "");
			var previous = Datasets.evaluate(head, pick, parser.parse(question), snapshot);
			return compare(live.version(), previous, candidate);
		} catch (ResponseStatusException ex) {
			if (ex.getStatusCode().value() != 422) {
				throw ex;
			}
			return new Report(live.version(), ex.getReason(), null, false, false, null, List.of());
		}
	}

	static Report compare(int version, Answer previous, Answer candidate) {
		boolean same = previous.measure().equals(candidate.measure()) && previous.op().equals(candidate.op());
		boolean axes = previous.group().equals(candidate.group()) && Objects.equals(column(previous), column(candidate));
		var before = new Summary(previous.measure(), previous.op(), previous.total(), previous.rows(), previous.group(), column(previous));
		var changes = new ArrayList<Change>();
		if (same && axes && !candidate.group().isEmpty()) {
			var old = points(previous);
			var next = points(candidate);
			var keys = new LinkedHashSet<>(old.keySet());
			keys.addAll(next.keySet());
			for (var key : keys) {
				var a = old.get(key);
				var b = next.get(key);
				if (!Objects.equals(a, b)) {
					changes.add(new Change(key, a, b, a == null || b == null ? null : delta(a.value(), b.value())));
				}
			}
		}
		return new Report(version, null, before, same, axes, same ? delta(previous.total(), candidate.total()) : null, changes);
	}

	private static String delta(String a, String b) {
		if (a == null || b == null) {
			return null;
		}
		return new BigDecimal(b).subtract(new BigDecimal(a)).stripTrailingZeros().toPlainString();
	}

	private static String column(Answer answer) {
		return answer.cross() == null ? null : answer.cross().field();
	}

	private static Map<Axis, Value> points(Answer answer) {
		var points = new LinkedHashMap<Axis, Value>();
		for (Row row : answer.groups()) {
			points.put(new Axis("row", row.label(), null), new Value(row.value(), row.rows()));
		}
		if (answer.cross() != null) {
			for (var column : answer.cross().columns()) {
				points.put(new Axis("column", null, column.label()), new Value(column.value(), column.rows()));
				for (var cell : column.cells()) {
					points.put(new Axis("cell", cell.label(), column.label()), new Value(cell.value(), cell.rows()));
				}
			}
		}
		return points;
	}

	record Summary(String measure, String op, String total, int rows, String group, String column) {
	}

	record Axis(String kind, String row, String column) {
	}

	record Value(String value, int rows) {
	}

	record Change(Axis axis, Value before, Value after, String delta) {
	}

	record Report(int version, String error, Summary before, boolean sameMeasure, boolean sameAxes, String delta, List<Change> changes) {
	}
}
