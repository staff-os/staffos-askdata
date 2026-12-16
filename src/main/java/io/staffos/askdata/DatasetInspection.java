
package io.staffos.askdata;

import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetPolicies.Decision;
import io.staffos.askdata.DatasetScope.Rule;
import io.staffos.askdata.DatasetScope.State;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.PolicySubjects.Subject;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/** 用目录中的真实主组织复现数据范围，不代替目标用户登录或获取平台角色。 */
final class DatasetInspection {
	private final DatasetPolicies service;
	private final Actor manager;
	private final Head head;
	private final Snapshot snapshot;
	private final Subject target;
	private final PolicyInspection.Result global;
	private final Rule personal;
	private final Rule team;
	final String fingerprint;

	DatasetInspection(DatasetPolicies service, Actor manager, Head head, Snapshot snapshot, State state, Subject target) {
		this.service = service;
		this.manager = manager;
		this.head = head;
		this.snapshot = snapshot;
		this.target = target;
		personal = state.find(target.key());
		team = state.find(target.primary());
		global = globalPolicy();
		fingerprint = fingerprint(global);
	}

	private PolicyInspection.Result globalPolicy() {
		return PolicyInspection.evaluate(service.access, manager, target, new PolicyInspection.Input(target.key(), null, null, null));
	}

	private String fingerprint(PolicyInspection.Result result) {
		var access = service.access;
		return Store.hash(service.store.json.writeValueAsString(Arrays.asList(result.personal(), result.organization(), result.effective(),
			access.revision(manager.tenant(), target.key()), access.revision(manager.tenant(), target.primary()))));
	}

	void confirm(HttpServletRequest request) {
		var current = new PolicySubjects(service.access, manager, request).require(target.key());
		conflict(target.equals(current) && fingerprint.equals(fingerprint(globalPolicy())), "人员归属或全局权限已变化，请刷新");
	}

	Report report(Rule draft) {
		return new Report(target, global.reason(), global.effective() == null ? null : global.effective().minGroup(), personal, team,
			evaluate(personal, team).result(), draft == null ? null : evaluate(draft, team).result());
	}

	boolean unchangedSince(java.time.Instant at) {
		return Stream.of(personal, team).filter(Objects::nonNull)
			.noneMatch(r -> r.enabled() && r.expiresAt() != null && r.expiresAt().isAfter(at) && !r.valid());
	}

	// 只核对两人实际可见的原始分组。投影会合并脱敏后的同名分组，不能用来判断记录重合。
	Comparison comparePerson(DatasetInspection other) {
		var left = evaluate(personal, team);
		var right = other.evaluate(other.personal, other.team);
		int common = 0;
		for (var group : snapshot.groups()) {
			if (left.includes(group) && right.includes(group)) {
				common += group.rows();
			}
		}
		var first = person(left);
		var second = other.person(right);
		return new Comparison(first, second, first.range().rows() - common, common, second.range().rows() - common);
	}

	private Person person(Evaluated result) {
		Summary range = result.summary();
		var inherited = range.hidden().stream().filter(name -> Stream.of(personal, team).filter(Objects::nonNull).noneMatch(r -> r.hidden().contains(name)))
			.toList();
		return new Person(target, global.reason(), global.effective() == null ? null : global.effective().minGroup(), range, inherited);
	}

	Member compare(Rule proposed) {
		var before = evaluate(personal, team);
		var after = evaluate(personal, proposed);
		int added = 0;
		int removed = 0;
		// 对齐同一快照中的分组，避免总行数相同时掩盖可见范围替换。
		for (var group : snapshot.groups()) {
			boolean old = before.includes(group);
			boolean next = after.includes(group);
			if (next && !old) {
				added += group.rows();
			} else if (old && !next) {
				removed += group.rows();
			}
		}
		return new Member(target, global.reason(), global.effective() == null ? null : global.effective().minGroup(), before.summary(), after.summary(), added,
			removed);
	}

	private Evaluated evaluate(Rule user, Rule organization) {
		var rules = Stream.of(user, organization).filter(Objects::nonNull).toList();
		String uid = target.key().substring(5);
		boolean reader = head.spec().readers().contains(uid);
		String source = rules.isEmpty() ? reader ? "指定读者" : "未授权" : rules.size() == 2 ? "个人与主组织" : user == null ? "仅主组织" : "仅个人";
		var policy = global.effective();
		if (policy == null) {
			return new Evaluated(null, new Outcome(source, global.restrictions(), 0, Decision.denied()));
		}
		if (!DatasetScope.permitted(head, uid, policy, rules)) {
			var reasons = rules.isEmpty() ? List.of(reader ? "全局范围受限，指定读者还需配置数据集授权" : "未指定为读者，也未配置个人或主组织规则")
				: rules.stream().filter(r -> !r.valid()).map(r -> (r == user ? "个人" : "主组织") + (r.enabled() ? "授权已过期" : "授权已停用")).toList();
			return new Evaluated(null, new Outcome(source, reasons, 0, Decision.denied()));
		}
		var scope = new DatasetScope(head, rules, policy.minGroup(), "", true);
		int matched = snapshot.groups().stream().filter(scope::matchesRows).mapToInt(g -> g.rows()).sum();
		var decision = service.summarize(manager, head, snapshot, scope);
		var reasons = matched == 0 ? List.of("当前快照中没有符合授权条件的数据")
			: decision.rows() < matched ? List.of("最小样本限制过滤了 " + (matched - decision.rows()) + " 行") : List.<String> of();
		return new Evaluated(scope, new Outcome(source, reasons, matched, decision));
	}

	record Pair(String left, String right, int version, String base) {
	}

	record Person(Subject target, String globalReason, Integer minimum, Summary range, List<String> dependentHidden) {
	}

	record Comparison(Person left, Person right, int leftOnly, int common, int rightOnly) {
	}

	private record Evaluated(DatasetScope scope, Outcome result) {
        boolean includes(DatasetModel.Group group) {
            return scope != null && scope.visible(group);
        }

        Summary summary() {
            var d = result.decision();
            return new Summary(result.source(), result.reasons(), d.enabled(), d.rows(), d.hidden(), d.masked(), d.metrics(), d.terms());
        }
    }

	record Summary(String source, List<String> reasons, boolean enabled, int rows, List<String> hidden, List<String> masked, List<String> metrics,
		List<String> terms) {
	}

	record Member(Subject target, String globalReason, Integer minimum, Summary before, Summary after, int added, int removed) {
	}

	record Input(String subject, int version, String base) {
	}

	record Outcome(String source, List<String> reasons, int matched, Decision decision) {
	}

	record Report(Subject target, String globalReason, Integer minimum, Rule personal, Rule organization, Outcome before, Outcome after) {
	}
}
