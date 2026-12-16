
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Definitions.Version;
import io.staffos.askdata.Sales.Context;
import io.staffos.askdata.Sales.Plan;
import io.staffos.askdata.SourceController.Info;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// 记录标准化的查询意图。历史编号与短期追问凭证分离，不落用户原文和金额。
final class SalesJournal {
	private static final String KIND = "salesHistory";
	private static final Map<String, String> GROUPS = Map.of("total", "合计", "region", "按区域", "channel", "按渠道", "both", "区域 × 渠道", "month", "按月");
	private final Store store;

	SalesJournal(Store store) {
		this.store = store;
	}

	private String stamp(Actor a, String snapshot, String version) {
		return Store.hash(store.json.writeValueAsString(List.of(a.tenant(), a.uid(), a.version(), snapshot, version)));
	}

	String record(Actor a, String snapshot, Plan plan, String version, String previous) {
		var id = Store.id();
		var entry = new Entry(id, previous, plan, stamp(a, snapshot, version), Instant.now());
		store.put(a.tenant(), KIND, id, a.uid(), entry);
		return id;
	}

	private java.sql.Timestamp cutoff() {
		return java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(1)));
	}

	void clean() {
		store.db.update("DELETE FROM asset WHERE kind=? AND modified<?", KIND, cutoff());
	}

	private List<Step> available(Actor a, Info active, List<Version> versions) {
		if (active == null) {
			return List.of();
		}
		var rows = store.db.query("SELECT content FROM asset WHERE tenant=? AND kind=? AND owner_id=? AND modified>? ORDER BY modified DESC,id LIMIT 80",
			(rs, i) -> store.json.readValue(rs.getString(1), Entry.class), a.tenant(), KIND, a.uid(), cutoff());
		var result = new ArrayList<Step>();
		for (var e : rows) {
			var plan = e.plan();
			var v = versions.stream().filter(x -> x.rule().key().equals(plan.metric())).findFirst().orElse(null);
			String version = v == null ? "" : v.id();
			if (!e.stamp().equals(stamp(a, active.id(), version)) || v == null && !a.policy().metrics().contains(plan.metric())) {
				continue;
			}
			var title = v == null ? Sales.BASE.get(plan.metric()).get(0) : v.rule().domain() + " · " + v.rule().name() + " · " + plan.metric();
			result.add(new Step(e.id(), e.previous(), title, GROUPS.get(plan.group()), plan, e.at(), version));
		}
		// 只回传本次能够打开的上游步骤。删除、换版或过期形成断点。
		var keys = result.stream().map(Step::id).toList();
		return result.stream()
			.map(s -> s.previous() != null && !keys.contains(s.previous()) ? new Step(s.id(), null, s.title(), s.group(), s.plan(), s.at(), s.version()) : s)
			.toList();
	}

	Object handle(Sales sales, Actor a, String action, Sales.Question q, HttpServletRequest r) {
		check(q.text() == null && q.mode() == null && q.adjustment() == null && q.dataset() == null, "历史操作不能混入新问题或查询条件");
		check(List.of("list", "resume", "remove", "clear").contains(action), "未知的历史操作");
		boolean target = "resume".equals(action) || "remove".equals(action);
		check(target ? q.parent() != null && q.parent().matches("[a-f0-9-]{36}") : q.parent() == null, "请核对历史编号");
		if ("clear".equals(action)) {
			sales.access.confirm(r, a);
			store.db.update("DELETE FROM asset WHERE tenant=? AND kind=? AND owner_id=?", a.tenant(), KIND, a.uid());
			return Map.of("items", List.of());
		}
		var active = store.get(a.tenant(), "active", "sales", Info.class);
		var versions = sales.defs.active(a);
		var items = available(a, active, versions);
		sales.access.confirm(r, a);
		if (target) {
			var found = items.stream().filter(s -> s.id().equals(q.parent())).findFirst().orElse(null);
			conflict(found != null, "此记录已删除、过期或数据范围已变化，请重新提问");
			if ("resume".equals(action)) {
				var c = new Context(a.uid(), a.version(), active.id(), found.plan(), found.version(), 0, found.id());
				var answer = sales.execute(r, a, c, versions, c.plan(), false, "history", "notCalled", 0, null);
				var path = new ArrayList<Step>();
				for (Step step = found; step != null && path.size() < items.size();) {
					path.add(0, step);
					String parent = step.previous();
					step = parent == null ? null : items.stream().filter(s -> s.id().equals(parent)).findFirst().orElse(null);
				}
				answer.put("trail", path);
				return answer;
			}
			int count = store.db.update("DELETE FROM asset WHERE tenant=? AND kind=? AND owner_id=? AND id=?", a.tenant(), KIND, a.uid(), q.parent());
			conflict(count == 1, "记录已变化，请刷新");
			items = available(a, active, versions);
			sales.access.confirm(r, a);
		}
		return Map.of("items", items, "batch", active == null ? "" : active.batch());
	}

	record Entry(String id, String previous, Plan plan, String stamp, Instant at) {
	}

	record Step(String id, String previous, String title, String group, Plan plan, Instant at, String version) {
	}
}
