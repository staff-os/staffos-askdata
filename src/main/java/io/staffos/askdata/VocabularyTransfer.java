
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.Datasets.Attribute;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.Definitions.Condition;
import io.staffos.askdata.Vocabulary.Book;
import io.staffos.askdata.Vocabulary.Term;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.server.ResponseStatusException;

/** 只续接同一数据集最后的发布词典。字段统一换名，固定条件按原顺序逐条核对。 */
final class VocabularyTransfer {
	private VocabularyTransfer() {
	}

	static Source find(Store store, long tenant, Head head, String kind) {
		var old = DatasetPredecessor.find(store, tenant, head, kind);
		if (old == null) {
			return null;
		}
		String key = old.id() + ":" + old.version();
		var book = store.get(tenant, kind, key, Book.class);
		if (book == null || book.terms().isEmpty()) {
			return null;
		}
		var fields = old.spec().outputs().stream().map(f -> new Attribute(f.label(), f.role(), f.op())).toList();
		return new Source(old.version(), book, fields);
	}

	static Report inspect(Source source, Request input, Head head, Snapshot snapshot) {
		conflict(source != null && source.book().id().equals(input.source()), "来源词典已变化，请刷新");
		var picks = input.picks();
		check(picks != null && !picks.isEmpty() && picks.size() <= source.book().terms().size(), "请勾选需要续接的术语");
		check(input.mapping() != null && input.mapping().size() <= source.fields().size(), "请核对字段对照");
		var names = new HashSet<String>();
		var issues = new LinkedHashMap<String, String>();
		var terms = new ArrayList<Term>();
		for (var pick : picks) {
			check(pick != null && names.add(pick.name()), "请勿重复选择术语");
			var origin = source.book().terms().stream().filter(t -> t.name().equals(pick.name())).findFirst();
			check(origin.isPresent(), "术语不在来源词典中");
			var old = origin.get();
			check(pick.values() != null && pick.values().size() == old.conditions().stream().mapToInt(c -> c.values().size()).sum(), "不能增加或移除原有条件");
			try {
				var items = new ArrayList<Condition>();
				int start = 0;
				for (var c : old.conditions()) {
					int end = start + c.values().size();
					items.add(new Condition(target(source, input, head, c.field()), pick.values().get(start), pick.values().subList(start + 1, end)));
					start = end;
				}
				var term = new Term(old.name(), old.aliases(), old.domain(), old.objectName(), old.description(), target(source, input, head, old.field()),
					items.isEmpty() ? null : items.get(0), items.size() < 2 ? null : items.subList(1, items.size()), old.guide());
				Vocabulary.validate(head, List.of(term), snapshot);
				terms.add(term);
			} catch (ResponseStatusException e) {
				if (e.getStatusCode().value() != 422) {
					throw e;
				}
				issues.put(old.name(), e.getReason());
			}
		}
		return new Report(issues.isEmpty() ? terms : List.of(), issues, new ArrayList<>());
	}

	private static String target(Source source, Request input, Head head, String label) {
		String next = input.mapping().get(label);
		var field = source.fields().stream().filter(f -> f.label().equals(label)).findFirst();
		check(field.isPresent() && head.spec().outputs().stream().anyMatch(f -> f.label().equals(next) && f.role().equals(field.get().role())),
			"请为「" + label + "」选择同角色的本版字段");
		return next;
	}

	record Source(int version, Book book, List<Attribute> fields) {
	}

	record Request(int version, String source, Map<String, String> mapping, List<Pick> picks) {
	}

	record Pick(String name, List<String> values) {
	}

	record Report(List<Term> terms, Map<String, String> issues, List<Vocabulary.Example> examples) {
	}
}
