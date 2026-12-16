
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DatasetModel.Field;
import io.staffos.askdata.DatasetModel.Snapshot;
import io.staffos.askdata.DatasetScope.Rule;
import io.staffos.askdata.DatasetScope.State;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.PolicySubjects.Subject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 批量操作只接收主体和期限，从服务端原规则复制行列与指标范围。 */
final class GrantExpiry {
	private GrantExpiry() {
	}

	static Report preview(Store store, Actor a, Head head, State state, Request input, Snapshot data, PolicySubjects directory) {
		var keys = input.subjects();
		check(keys != null && !keys.isEmpty() && keys.size() <= 20 && keys.stream().distinct().count() == keys.size(), "请选择 1 至 20 个不同的授权对象");
		var reason = input.reason();
		check(reason != null && !reason.isBlank() && reason.length() <= 120 && reason.chars().noneMatch(Character::isISOControl), "请填写 1 至 120 字的单行变更原因");
		boolean disable = "disable".equals(input.operation());
		Instant now = Instant.now();
		check(disable ? input.expiresAt() == null : "deadline".equals(input.operation()) && input.expiresAt() != null && input.expiresAt().isAfter(now),
			"停用无需设置时间，改期请选择未来时间");
		var dimensions = head.spec().outputs().stream().filter(f -> !f.numeric()).map(Field::label).toList();
		var changes = new ArrayList<Entry>();
		for (String key : keys) {
			var rule = state.find(key);
			check(rule != null && rule.enabled() && !rule.subject().equals("user-" + a.uid()), "仅可选择本版已配置且未停用的其他授权对象");
			// 人员离职后仍允许收回权限。改期与单条编辑使用相同的主体校验。
			var target = disable ? PolicySubjects.numberOnly(key) : directory.require(key);
			var next = new Rule(key, !disable, disable ? rule.expiresAt() : input.expiresAt(), rule.rows(), rule.hidden(), rule.masked(), rule.indicatorScope(),
				rule.alternatives());
			var rows = new RowGroups(rule, dimensions);
			int matched = data.groups().stream().filter(rows::matches).mapToInt(DatasetModel.Group::rows).sum();
			changes.add(new Entry(target, rule.expiresAt() != null && !rule.expiresAt().isAfter(now), matched, rule, next));
		}
		int count = (int) changes.stream().filter(Entry::changed).count();
		check(count > 0, "所选规则的期限均未改变");
		var stamp = Store.hash(store.json.writeValueAsString(
			List.of(a.tenant(), a.uid(), a.version(), head.id(), head.version(), head.digest(), state.revision(), input.operation(), reason, changes)));
		return new Report(stamp, changes, count);
	}

	static State apply(Store store, Actor a, Head head, State state, Request input, Report report) {
		conflict(report.stamp().equals(input.stamp()), "批量预览已失效，请重新核对");
		var now = Instant.now();
		var rules = new ArrayList<>(state.rules());
		for (var entry : report.entries()) {
			var old = entry.before();
			conflict(entry.expired() == (old.expiresAt() != null && !old.expiresAt().isAfter(now))
				&& (!entry.after().enabled() || entry.after().expiresAt().isAfter(now)), "授权期限已变化，请重新核对");
			rules.set(rules.indexOf(old), entry.after());
		}
		check(store.json.writeValueAsString(rules).length() <= 2000000, "授权规则过多，请减少选择值");
		var next = new State(head.version(), Store.id(), rules);
		store.put(a.tenant(), DatasetScope.KIND, head.id(), a.uid(), next);
		var batch = new Batch(next.revision(), input.operation(), input.reason().strip(), report.changed());
		for (var entry : report.entries()) {
			if (entry.changed()) {
				String id = Store.id();
				var change = new DatasetPolicies.Change(id, head.version(), Long.toString(a.uid()), now, entry.before(), entry.after(), null, batch);
				store.put(a.tenant(), "datasetPolicyLog", head.id() + ":" + id, a.uid(), change);
			}
		}
		return next;
	}

	record Request(int version, String base, List<String> subjects, String operation, Instant expiresAt, String reason, String stamp) {
	}

	record Entry(Subject target, boolean expired, int matched, Rule before, Rule after) {
		boolean changed() {
			return !before.equals(after);
		}
	}

	record Report(String stamp, List<Entry> entries, int changed) {
	}

	record Batch(String id, String operation, String reason, int count) {
	}
}
