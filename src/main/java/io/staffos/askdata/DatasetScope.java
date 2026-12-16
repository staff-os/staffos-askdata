
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Group;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.IndicatorMath.Plan;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** 先按原始维度筛行，再重建有权访问的字段与快照。管理预览和真实问数使用同一实现。 */
final class DatasetScope {
	static final String KIND = "datasetPolicy";
	static final String MASK = "******";
	final String stamp;
	final List<Rule> rules;
	private final List<RowGroups> rowGroups;
	final int minimum;
	final Set<String> hidden = new HashSet<>();
	final Set<String> masked = new HashSet<>();
	final Head view;
	final List<String> dimensions;
	final List<String> measures;
	final boolean managed;

	static State state(Store store, long tenant, Head h) {
		var s = store.get(tenant, KIND, h.id(), State.class);
		if (s == null) {
			return new State(h.version(), "", List.of());
		}
		// 换版后保持精细管控，旧条件不套到结构可能不同的新版。
		return s.version() == h.version() ? s : new State(h.version(), s.revision(), List.of());
	}

	static DatasetScope resolve(Store store, Actor a, Head h) {
		if (!h.active() || !a.has("query:run")) {
			return null;
		}
		var state = state(store, a.tenant(), h);
		boolean owner = h.owner().equals(Long.toString(a.uid()));
		var rules = owner ? List.<Rule> of() : Stream.of(state.find("user-" + a.uid()), state.find("org-" + a.org())).filter(Objects::nonNull).toList();
		if (!permitted(h, Long.toString(a.uid()), a.policy(), rules)) {
			return null;
		}
		String stamp = rules.isEmpty() ? ""
			: Store.hash(store.json.writeValueAsString(List.of(a.tenant(), a.uid(), a.version(), h.id(), h.version(), state.revision())));
		return new DatasetScope(h, rules, a.policy().minGroup(), stamp, !state.revision().isEmpty());
	}

	static boolean permitted(Head head, String uid, Access.Policy policy, List<Rule> rules) {
		return rules.isEmpty() ? SourceController.fullScope(policy) && (head.owner().equals(uid) || head.spec().readers().contains(uid))
			: rules.stream().allMatch(Rule::valid);
	}

	static DatasetScope require(Store store, Actor a, Head h) {
		var scope = resolve(store, a, h);
		permit(scope != null);
		return scope;
	}

	boolean limited() {
		return minimum > 0 || !hidden.isEmpty() || !masked.isEmpty() || rules.stream().anyMatch(r -> !r.rows().isEmpty() || r.restricted());
	}

	DatasetScope(Head h, List<Rule> rules, int minimum, String stamp, boolean managed) {
		this.rules = rules;
		this.minimum = minimum;
		this.managed = managed;
		this.stamp = stamp;
		var spec = h.spec();
		var fields = spec.outputs();
		dimensions = fields.stream().filter(f -> !f.numeric()).map(Field::label).toList();
		rowGroups = rules.stream().map(rule -> new RowGroups(rule, dimensions)).toList();
		measures = fields.stream().filter(Field::numeric).map(Field::label).toList();
		for (var rule : rules) {
			hidden.addAll(rule.hidden());
			masked.addAll(rule.masked());
		}
		if (!hidden.isEmpty() || !masked.isEmpty()) {
			var restricted = new HashSet<>(hidden);
			restricted.addAll(masked);
			hidden.addAll(new CalculatedRows(spec, new DatasetRelations(spec)).dependents(restricted));
		}
		masked.removeAll(hidden);
		var kept = fields.stream().filter(f -> !hidden.contains(f.label())).toList();
		var projected = new DatasetModel.Spec(spec.id(), spec.version(), spec.name(), spec.main(), spec.lookup(), spec.strict(), kept, List.of());
		view = new Head(h.id(), h.version(), h.owner(), projected, h.summary(), h.digest(), h.active(), h.time(), null);
	}

	boolean matchesRows(Group g) {
		for (var filter : rowGroups) {
			if (!filter.matches(g)) {
				return false;
			}
		}
		return true;
	}

	boolean visible(Group group) {
		return group.rows() >= minimum && matchesRows(group);
	}

	Snapshot project(Snapshot snapshot) {
		if (!limited()) {
			return snapshot;
		}
		List<Group> selected = new ArrayList<>();
		for (var g : snapshot.groups()) {
			if (!visible(g)) {
				continue;
			}
			var labels = new ArrayList<String>();
			var values = new ArrayList<DatasetModel.Stat>();
			for (int i = 0; i < dimensions.size(); i++) {
				String field = dimensions.get(i);
				if (!hidden.contains(field)) {
					labels.add(masked.contains(field) ? MASK : g.dimensions().get(i));
				}
			}
			for (int i = 0; i < measures.size(); i++) {
				if (!hidden.contains(measures.get(i))) {
					values.add(g.values().get(i));
				}
			}
			selected.add(new Group(labels, values, g.rows()));
		}
		return new Snapshot(null, selected);
	}

	boolean plain(String name) {
		return !hidden.contains(name) && !masked.contains(name);
	}

	private Rule excludedBy(String code) {
		for (var rule : rules) {
			if (rule.restricted() && !rule.indicatorScope().codes().contains(code)) {
				return rule;
			}
		}
		return null;
	}

	// 仅在所有者预览中说明首个限制。依赖按执行计划中的实际版本追踪。
	String restriction(Plan plan, boolean child) {
		if (plan == null) {
			return "";
		}
		var rule = excludedBy(plan.rule().code());
		if (rule != null) {
			String source = rule.subject().startsWith("user-") ? "个人" : "主组织";
			return source + "未开放" + (child ? "依赖项「" + plan.rule().name() + "」" : "此指标");
		}
		var left = restriction(plan.left(), true);
		return left.isEmpty() ? restriction(plan.right(), true) : left;
	}

	private Plan sanitize(Plan p) {
		if (p == null) {
			return null;
		}
		var r = p.rule();
		// 每层都按计划实际锁定的编码检查，禁止通过衍生指标或历史看板绕过。
		if (excludedBy(r.code()) != null) {
			return null;
		}
		if (r.scope() != null && (!r.scope().visible(c -> plain(c.field())) || rowGroups.stream().anyMatch(g -> !g.allows(r.scope())))
			|| p.left() == null && (!plain(r.left()) || r.atTime() && !plain(r.timeField()))) {
			return null;
		}
		var left = sanitize(p.left());
		var right = sanitize(p.right());
		if (p.left() != null && left == null || p.right() != null && right == null) {
			return null;
		}
		var rule = new IndicatorMath.Rule(r.code(), r.name(), r.domain(), r.description(), r.owner(), r.op(), r.left(), r.right(), r.condition(),
			r.axes().stream().filter(axis -> !hidden.contains(axis)).toList(), r.unit(), r.scale(), r.predicate(), r.validity(), r.aliases(), r.timeField());
		return new Plan(p.id(), p.version(), rule, left, right);
	}

	Vocabulary.Book filter(Vocabulary.Book source) {
		var visible = limited() ? source.forQuery() : source;
		return new Vocabulary.Book(visible.id(), visible.version(),
			visible.terms().stream().filter(
				t -> plain(t.field()) && t.conditions().stream().allMatch(c -> plain(c.field())) && rowGroups.stream().allMatch(g -> g.allows(t.conditions())))
				.toList());
	}

	DatasetIndicators.Catalog filter(DatasetIndicators.Catalog registry) {
		if (!limited()) {
			return registry;
		}
		return new DatasetIndicators.Catalog(registry.id(), registry.items().stream().map(this::sanitize).filter(Objects::nonNull).toList());
	}

	void checkFilter(String field) {
		check(field != null && plain(field), "筛选字段不可用");
	}

	record Filter(String field, List<String> values) {
	}

	record IndicatorScope(boolean all, List<String> codes) {
	}

	record Rule(String subject,boolean enabled,Instant expiresAt,List<Filter> rows,List<String> hidden,List<String> masked,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) IndicatorScope indicatorScope,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<List<Filter>> alternatives) {
        Rule(String subject, boolean enabled, Instant expiresAt, List<Filter> rows, List<String> hidden, List<String> masked, IndicatorScope indicatorScope) {
            this(subject, enabled, expiresAt, rows, hidden, masked, indicatorScope, null);
        }

        Rule(String subject,boolean enabled,Instant expiresAt,List<Filter> rows,List<String> hidden,List<String> masked) {
            this(subject, enabled, expiresAt, rows, hidden, masked, null);
        }

        boolean restricted() {
            return indicatorScope != null && !indicatorScope.all();
        }

        boolean valid(){
            return enabled && (expiresAt==null || expiresAt.isAfter(Instant.now()));
        }
    }

	record State(int version,String revision,List<Rule> rules) {
        Rule find(String subject){
            return rules.stream().filter(r->r.subject().equals(subject)).findFirst().orElse(null);
        }
    }
}
