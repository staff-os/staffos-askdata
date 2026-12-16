
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetScope.Rule;
import io.staffos.askdata.DatasetScope.State;
import io.staffos.askdata.Datasets.Head;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** 数据集所有者在已发布版本上独立配置问数范围，不能改变 StaffOS 中的授权。 */
@org.springframework.stereotype.Component
class DatasetPolicies {
	final Store store;
	final Access access;
	final Vocabulary vocabulary;

	DatasetPolicies(Store store, Access access, Vocabulary vocabulary) {
		this.store = store;
		this.access = access;
		this.vocabulary = vocabulary;
	}

	private Head owned(Actor a, String id, boolean lock) {
		SourceController.manage(a);
		a.require("access:read");
		if (lock) {
			store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind=? AND id=? FOR UPDATE", String.class, a.tenant(), Datasets.HEAD, id);
		}
		var h = store.need(a.tenant(), Datasets.HEAD, id, Head.class);
		permit(h.active() && h.owner().equals(Long.toString(a.uid())));
		return h;
	}

	private Snapshot snapshot(long t, Head h) {
		return store.need(t, "datasetValues", h.id() + ":" + h.version(), Snapshot.class);
	}

	private Map<String, List<String>> options(Head h, Snapshot data) {
		Map<String, List<String>> values = new LinkedHashMap<>();
		for (Field f : h.spec().outputs()) {
			if (!f.numeric()) {
				int i = values.size();
				values.put(f.label(),
					data.groups().stream().map(g -> g.dimensions().get(i)).filter(Objects::nonNull).filter(v -> !v.isBlank()).distinct().sorted().toList());
			}
		}
		return values;
	}

	private static void dependencies(IndicatorMath.Plan plan, java.util.Set<String> codes) {
		if (plan != null) {
			codes.add(plan.rule().code());
			dependencies(plan.left(), codes);
			dependencies(plan.right(), codes);
		}
	}

	private static IndicatorOption option(IndicatorMath.Plan plan) {
		var codes = new java.util.LinkedHashSet<String>();
		dependencies(plan.left(), codes);
		dependencies(plan.right(), codes);
		return new IndicatorOption(plan.rule().code(), plan.rule().name(), plan.version(), List.copyOf(codes));
	}

	Object workspace(String dataset, HttpServletRequest req) {
		var a = access.actor(req, "access:read");
		var h = owned(a, dataset, false);
		var state = DatasetScope.state(store, a.tenant(), h);
		var history = store.db.query("SELECT content FROM asset WHERE tenant=? AND kind='datasetPolicyLog' AND id LIKE ? ORDER BY modified DESC,id LIMIT 100",
			(rs, i) -> store.json.readValue(rs.getString(1), Change.class), a.tenant(), h.id() + ":%");
		var values = options(h, snapshot(a.tenant(), h));
		var indicators = DatasetIndicators.registered(store, a, h).items().stream().map(DatasetPolicies::option).toList();
		var previous = GrantTransfer.source(store, a, h);
		access.confirm(req, a);
		conflict(owned(a, dataset, false).version() == h.version(), "数据集已更新");
		var result = new LinkedHashMap<String, Object>(Map.of("peopleDirectory", Boolean.TRUE.equals(req.getAttribute("staffDirectory")), "orgDirectory",
			Boolean.TRUE.equals(req.getAttribute("staffOrganizations")), "state", state, "history", history, "readers", h.spec().readers(), "options", values,
			"rows", h.summary().rows(), "indicators", indicators, "canReadIndicators", a.has("definition:read")));
		if (previous != null) {
			result.put("previous", previous);
		}
		return result;
	}

	Object subjects(String dataset, PolicySubjects.Search input, HttpServletRequest req) {
		var a = access.actor(req, "access:manage");
		var head = owned(a, dataset, false);
		var result = new PolicySubjects(access, a, req).find(input);
		access.confirm(req, a);
		conflict(owned(a, dataset, false).version() == head.version(), "数据集已更新");
		return result;
	}

	private static boolean valid(List<String> items, List<String> allowed) {
		return items != null && items.stream().allMatch(v -> v != null && allowed.contains(v)) && items.stream().distinct().count() == items.size();
	}

	static void validate(Head h, Rule rule, Map<String, List<String>> values) {
		check(
			rule != null && rule.subject() != null && rule.subject().matches("(user|org)-(0|[1-9][0-9]{0,18})") && !rule.subject().equals("user-" + h.owner()),
			"请填写有效的其他人员或主组织编号");
		check(!rule.enabled() || rule.valid(), "授权期限已过");
		check(valid(rule.hidden(), h.spec().outputs().stream().map(Field::label).toList()) && valid(rule.masked(), new ArrayList<>(values.keySet()))
			&& java.util.Collections.disjoint(rule.hidden(), rule.masked()), "字段无效、重复或同时隐藏与脱敏");
		RowGroups.validate(rule, values);
	}

	private static void validateIndicators(Actor a, Rule previous, Rule next, DatasetIndicators.Catalog registry) {
		var selection = next.indicatorScope();
		if (previous != null && previous.restricted()) {
			check(selection != null, "请保留指标范围或明确选择全部指标");
		}
		if (selection == null || previous != null && selection.equals(previous.indicatorScope())) {
			return;
		}
		permit(a.has("definition:read"));
		var allowed = registry.items().stream().map(p -> p.rule().code()).toList();
		check(valid(selection.codes(), allowed) && (!selection.all() || selection.codes().isEmpty()), "指标未审批、重复或范围冲突，请刷新");
	}

	Object comparePeople(String dataset, DatasetInspection.Pair input, HttpServletRequest req) {
		var a = access.actor(req, "access:manage");
		var h = owned(a, dataset, false);
		permit(new StaffDirectory(access, req).allowed(true));
		check(input.left() != null && input.right() != null && !input.left().equals(input.right()), "请选择两名不同人员");
		var state = DatasetScope.state(store, a.tenant(), h);
		conflict(input.version() == h.version() && state.revision().equals(input.base()), "授权或数据集已变化，请刷新");
		var directory = new PolicySubjects(access, a, req);
		var people = new ArrayList<PolicySubjects.Subject>();
		for (var key : List.of(input.left(), input.right())) {
			check(key.matches("user-(0|[1-9][0-9]{0,18})") && !key.equals("user-" + a.uid()), "请选择其他在职人员");
			var subject = directory.require(key);
			check(subject.verified(), "人员未核实，请重新选择");
			people.add(subject);
		}
		var data = snapshot(a.tenant(), h);
		var left = new DatasetInspection(this, a, h, data, state, people.get(0));
		var right = new DatasetInspection(this, a, h, data, state, people.get(1));
		var vocabularyId = vocabulary.current(a, h).id();
		var catalogId = DatasetIndicators.catalog(store, a, h).id();
		var checkedAt = Instant.now();
		var result = left.comparePerson(right);
		access.confirm(req, a);
		left.confirm(req);
		right.confirm(req);
		var current = owned(a, dataset, false);
		conflict(current.version() == h.version() && DatasetScope.state(store, a.tenant(), current).revision().equals(input.base())
			&& vocabularyId.equals(vocabulary.current(a, current).id()) && catalogId.equals(DatasetIndicators.catalog(store, a, current).id())
			&& left.unchangedSince(checkedAt) && right.unchangedSince(checkedAt), "数据或授权已变化，请刷新后重新对照");
		return Map.of("comparison", result, "checkedAt", checkedAt, "definitions", a.has("definition:read"));
	}

	Object inspect(String dataset, DatasetInspection.Input input, HttpServletRequest req) {
		var a = access.actor(req, "access:manage");
		var h = owned(a, dataset, false);
		permit(new StaffDirectory(access, req).allowed(true));
		check(input.subject() != null && input.subject().matches("user-(0|[1-9][0-9]{0,18})"), "请选择其他人员");
		var state = DatasetScope.state(store, a.tenant(), h);
		conflict(input.version() == h.version() && state.revision().equals(input.base()), "授权或数据集已变化，请刷新");
		var target = new PolicySubjects(access, a, req).require(input.subject());
		var inspection = new DatasetInspection(this, a, h, snapshot(a.tenant(), h), state, target);
		var report = inspection.report(null);
		access.confirm(req, a);
		inspection.confirm(req);
		conflict(owned(a, dataset, false).version() == h.version() && DatasetScope.state(store, a.tenant(), h).revision().equals(input.base()),
			"授权或数据集已变化，请刷新");
		return Map.of("report", report, "checkedAt", Instant.now());
	}

	private Decision simulate(Actor a, Head h, Snapshot data, List<Rule> rules) {
		if (rules.stream().anyMatch(r -> !r.valid())) {
			return Decision.denied();
		}
		return summarize(a, h, data, new DatasetScope(h, rules, 0, "", true));
	}

	Decision summarize(Actor a, Head h, Snapshot data, DatasetScope scope) {
		var projected = scope.project(data);
		var names = scope.view.spec().outputs().stream().filter(f -> !f.numeric()).map(Field::label).toList();
		var sample = new LinkedHashMap<List<String>, Integer>();
		for (var group : projected.groups()) {
			sample.merge(group.dimensions(), group.rows(), Integer::sum);
		}
		var groups = sample.entrySet().stream().limit(8).map(e -> new Sample(e.getKey(), e.getValue())).toList();
		var registry = DatasetIndicators.registered(store, a, h);
		var active = IndicatorValidity.effective(registry, IndicatorValidity.now());
		var visible = scope.filter(active);
		var metrics = visible.items().stream().map(p -> p.rule().name()).toList();
		var restrictions = new ArrayList<Restriction>();
		for (var plan : registry.items()) {
			String code = plan.rule().code();
			if (visible.find(code) != null) {
				continue;
			}
			var live = active.find(code);
			var reason = live == null ? "当前没有生效版本" : scope.restriction(live, false);
			restrictions.add(new Restriction(code, live == null ? plan.rule().name() : live.rule().name(), reason.isEmpty() ? "字段或筛选条件受限" : reason));
		}
		var terms = scope.filter(vocabulary.current(a, h)).terms().stream().map(Vocabulary.Term::name).toList();
		return new Decision(true, sample.values().stream().mapToInt(Integer::intValue).sum(), scope.hidden.stream().sorted().toList(),
			scope.masked.stream().sorted().toList(), names, groups, metrics, terms, restrictions);
	}

	private List<DatasetInspection> members(Actor a, Head h, Snapshot data, State state, Form input, HttpServletRequest req) {
		var keys = input.members();
		if (keys == null || keys.isEmpty()) {
			return List.of();
		}
		var staff = new StaffDirectory(access, req);
		permit(staff.allowed(true) && staff.allowed(false));
		String org = input.rule().subject();
		check(org.startsWith("org-") && "".equals(input.counterpart()), "成员核对仅适用于主组织授权，不能同时手动叠加");
		check(keys.size() <= 5 && keys.stream().distinct().count() == keys.size(), "最多选择五名不同的核对成员");
		var directory = new PolicySubjects(access, a, req);
		var checks = new ArrayList<DatasetInspection>();
		for (String key : keys) {
			check(key != null && key.matches("user-(0|[1-9][0-9]{0,18})") && !key.equals("user-" + a.uid()), "请选择其他人员进行核对");
			var person = directory.require(key);
			check(person.verified() && org.equals(person.primary()), "核对成员的主组织不匹配，请重新选择");
			checks.add(new DatasetInspection(this, a, h, data, state, person));
		}
		return checks;
	}

	Object expiry(String dataset, String action, GrantExpiry.Request input, HttpServletRequest req) {
		var a = access.actor(req, "access:manage");
		boolean apply = "expiryApply".equals(action);
		var h = owned(a, dataset, apply);
		var state = DatasetScope.state(store, a.tenant(), h);
		conflict(h.version() == input.version() && state.revision().equals(input.base()), "授权或数据集已变化，请刷新");
		var report = GrantExpiry.preview(store, a, h, state, input, snapshot(a.tenant(), h), new PolicySubjects(access, a, req));
		access.confirm(req, a);
		if (apply) {
			return GrantExpiry.apply(store, a, h, state, input, report);
		}
		var latest = owned(a, dataset, false);
		conflict(latest.version() == h.version() && DatasetScope.state(store, a.tenant(), latest).revision().equals(input.base()), "授权已变化，请刷新");
		return report;
	}

	Object transfer(String dataset, String action, GrantTransfer.Request input, HttpServletRequest req) {
		var a = access.actor(req, "access:manage");
		boolean apply = "transferApply".equals(action);
		var h = owned(a, dataset, apply);
		var state = DatasetScope.state(store, a.tenant(), h);
		conflict(h.version() == input.version() && state.revision().equals(input.base()) && state.rules().isEmpty(), "授权或数据集已变化，请刷新");
		var data = snapshot(a.tenant(), h);
		var report = GrantTransfer.preview(store, a, h, input, data, options(h, data));
		access.confirm(req, a);
		if (!apply) {
			var latest = owned(a, dataset, false);
			conflict(latest.version() == h.version() && DatasetScope.state(store, a.tenant(), latest).revision().equals(input.base()), "授权已变化，请刷新");
			return report;
		}
		conflict(report.stamp().equals(input.stamp()), "预览已失效，请重新核对旧版授权");
		var previous = store.need(a.tenant(), DatasetScope.KIND, dataset, State.class);
		var next = new State(h.version(), Store.id(), report.entries().stream().map(GrantTransfer.Entry::rule).toList());
		store.put(a.tenant(), DatasetScope.KIND, dataset, a.uid(), next);
		var time = Instant.now();
		for (var rule : next.rules()) {
			String id = Store.id();
			store.put(a.tenant(), "datasetPolicyLog", dataset + ":" + id, a.uid(),
				new Change(id, h.version(), Long.toString(a.uid()), time, previous.find(rule.subject()), rule, previous.version()));
		}
		return next;
	}

	Object change(String dataset, String action, Form input, HttpServletRequest req) {
		var a = access.actor(req, "access:manage");
		var h = owned(a, dataset, true);
		var state = DatasetScope.state(store, a.tenant(), h);
		conflict(input.version() == h.version() && state.revision().equals(input.base()), "授权或数据集已变化，请刷新");
		var data = snapshot(a.tenant(), h);
		var r = input.rule();
		validate(h, r, options(h, data));
		var registry = DatasetIndicators.registered(store, a, h);
		var before = state.find(r.subject());
		check(before == null || before.alternatives() == null || before.alternatives().isEmpty() || r.alternatives() != null, "请重新加载条件组，移除全部其他组时需要明确确认");
		validateIndicators(a, before, r, registry);
		// 已有授权始终可停用。启用时以当前平台身份为准，不能把手选组织当作人员的主组织。
		boolean revoking = !r.enabled() && (before != null || r.subject().startsWith("user-") && h.spec().readers().contains(r.subject().substring(5)));
		var target = revoking ? PolicySubjects.numberOnly(r.subject()) : new PolicySubjects(access, a, req).require(r.subject());
		boolean auto = target.verified() && r.subject().startsWith("user-");
		if (auto) {
			check("".equals(input.counterpart()) || target.primary().equals(input.counterpart()), "该组织并非当前主组织，请刷新并重新选择");
		}
		var other = state.find(auto ? target.primary() : input.counterpart());
		check("".equals(input.counterpart()) || other != null && other.subject().startsWith(r.subject().startsWith("user-") ? "org-" : "user-"), "请选择另一类已配置主体");
		var decision = simulate(a, h, data, Stream.of(r, other).filter(Objects::nonNull).toList());
		var inspection = auto ? new DatasetInspection(this, a, h, data, state, target) : null;
		var impact = auto ? inspection.report(r) : null;
		var members = members(a, h, data, state, input, req);
		var comparisons = members.stream().map(m -> m.compare(r)).toList();
		var fingerprints = members.stream().map(m -> m.fingerprint).toList();
		var stamp = Store.hash(store.json.writeValueAsString(
			List.of(a.tenant(), a.uid(), a.version(), h.id(), h.digest(), h.version(), state.revision(), r, registry.id(), target, input.counterpart(),
				other == null ? "" : other.subject(), decision, auto ? inspection.fingerprint : "", auto ? impact : "", comparisons, fingerprints)));
		access.confirm(req, a);
		if (auto) {
			inspection.confirm(req);
		}
		members.forEach(m -> m.confirm(req));
		if ("preview".equals(action)) {
			var response = new LinkedHashMap<String, Object>(
				Map.of("stamp", stamp, "decision", decision, "target", target, "automatic", auto, "combined", other == null ? "" : other.subject()));
			if (auto) {
				response.put("impact", impact);
			}
			if (!members.isEmpty()) {
				response.put("members", comparisons);
			}
			var effective = auto ? impact.after().decision() : decision;
			if (effective.enabled() && !r.rows().isEmpty()) {
				var dims = h.spec().outputs().stream().filter(f -> !f.numeric()).map(Field::label).toList();
				var groups = new RowGroups(r, dims);
				response.put("rowMatches", groups.counts(data, other == null ? null : new RowGroups(other, dims), auto ? impact.minimum() : 0));
			}
			return response;
		}
		check("apply".equals(action), "不支持的授权操作");
		conflict(stamp.equals(input.stamp()), "预览已失效，请重新预览");
		if (r.equals(before)) {
			return state;
		}
		var rules = new ArrayList<>(state.rules());
		rules.remove(before);
		rules.add(0, r);
		check(rules.size() <= 200, "每个版本最多配置 200 个主体");
		check(store.json.writeValueAsString(rules).length() <= 2000000, "授权规则过多，请减少选择值");
		var next = new State(h.version(), Store.id(), rules);
		store.put(a.tenant(), DatasetScope.KIND, dataset, a.uid(), next);
		store.put(a.tenant(), "datasetPolicyLog", dataset + ":" + next.revision(), a.uid(),
			new Change(next.revision(), h.version(), Long.toString(a.uid()), Instant.now(), before, r, null));
		return next;
	}

	record IndicatorOption(String code, String name, int version, List<String> dependencies) {
	}

	record Change(String id, int version, String actor, Instant time, Rule before, Rule after,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Integer sourceVersion,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) GrantExpiry.Batch batch) {
		Change(String id, int version, String actor, Instant time, Rule before, Rule after, Integer sourceVersion) {
			this(id, version, actor, time, before, after, sourceVersion, null);
		}
	}

	record Form(int version, String base, Rule rule, String counterpart, String stamp, List<String> members) {
        Form(int version, String base, Rule rule, String counterpart, String stamp) {
            this(version, base, rule, counterpart, stamp, null);
        }
    }

	record Restriction(String code, String name, String reason) {
	}

	record Decision(boolean enabled, int rows, List<String> hidden, List<String> masked, List<String> dimensions, List<Sample> samples, List<String> metrics,
		List<String> terms, List<Restriction> restrictions) {
		static Decision denied() {
			return new Decision(false, 0, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
		}
	}

	record Sample(List<String> labels, int rows) {
	}
}
