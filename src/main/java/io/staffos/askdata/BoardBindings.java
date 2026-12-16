
package io.staffos.askdata;

import static io.staffos.askdata.Store.conflict;

import io.staffos.askdata.DatasetBoards.Sheet;
import io.staffos.askdata.DatasetIndicators.Catalog;
import io.staffos.askdata.DatasetIndicators.Ticket;
import io.staffos.askdata.DatasetQuestion.Parsed;
import io.staffos.askdata.Datasets.Frame;
import io.staffos.askdata.Datasets.Head;
import io.staffos.askdata.DialogueParser.Intent;
import io.staffos.askdata.IndicatorMath.Plan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 按作品保存的目录定位已审核计划。缓存只在同一个读者、同一次请求内有效。 */
final class BoardBindings {
	static final String KIND = "indicatorIndex";
	private final Store store;
	private final long tenant;
	private final BoardProjection live;
	private final Map<String, Index> indexes = new HashMap<>();
	private final Map<String, Plan> plans = new HashMap<>();

	BoardBindings(Store store, long tenant, BoardProjection live) {
		this.store = store;
		this.tenant = tenant;
		this.live = live;
	}

	private static String key(Head h, String id) {
		return h.id() + ":" + h.version() + ":" + id;
	}

	// 与指标发布共用事务，避免每个看板保存一份递归公式和试算结果。
	static void archive(Store store, Access.Actor actor, Head head, Catalog previous) {
		if (!previous.id().isEmpty()) {
			var ids = new LinkedHashMap<String, String>();
			previous.items().forEach(plan -> ids.put(plan.rule().name(), plan.id()));
			store.put(actor.tenant(), KIND, key(head, previous.id()), actor.uid(), new Index(ids));
		}
	}

	static Plan historical(Store store, Access.Actor a, Head head, Sheet sheet, String name) {
		var index = store.need(a.tenant(), KIND, key(head, sheet.registry()), Index.class);
		String id = index.ids().get(name);
		conflict(id != null, "原指标缺少锁定记录，请重新制作看板");
		var ticket = store.need(a.tenant(), DatasetIndicators.HISTORY, key(head, id), Ticket.class);
		var p = ticket.plan();
		conflict("已发布".equals(ticket.state()) && id.equals(ticket.id()) && p != null && id.equals(p.id()) && name.equals(p.rule().name())
			&& IndicatorValidity.active(p, IndicatorValidity.now()), "原指标不可用，请重新制作看板");
		return p;
	}

	private Plan approved(String id, Frame f) {
		var ticket = store.get(tenant, DatasetIndicators.HISTORY, key(f.head(), id), Ticket.class);
		if (ticket == null || !"已发布".equals(ticket.state()) || !id.equals(ticket.id()) || ticket.plan() == null || !id.equals(ticket.plan().id())) {
			return null;
		}
		if (!IndicatorValidity.active(ticket.plan(), IndicatorValidity.now())) {
			return null;
		}
		var allowed = f.scope().filter(new Catalog(id, List.of(ticket.plan())));
		return allowed.items().isEmpty() ? null : allowed.items().get(0);
	}

	View resolve(Sheet sheet) {
		var f = live.frame;
		if (!sheet.dataset().equals(f.head().id()) || sheet.version() != f.head().version() || !sheet.digest().equals(f.head().digest())
			|| !sheet.book().equals(f.book().id())) {
			return null;
		}
		var changes = new ArrayList<Change>();
		Map<String, Plan> used = new LinkedHashMap<>();
		if (!sheet.registry().equals(f.registry().id())) {
			for (int i = 0; i < sheet.tiles().size(); i++) {
				String name = sheet.tiles().get(i).intent().query().measure();
				if (DatasetQuestion.COUNT.equals(name) || f.head().spec().outputs().stream().anyMatch(field -> field.label().equals(name))) {
					continue;
				}
				var index = indexes.computeIfAbsent(sheet.registry(), id -> store.get(tenant, KIND, key(f.head(), id), Index.class));
				var id = index == null ? null : index.ids().get(name);
				if (id == null) {
					return null;
				}
				var old = plans.computeIfAbsent(id, k -> approved(k, f));
				if (old == null || !name.equals(old.rule().name())) {
					return null;
				}
				var current = f.registry().find(old.rule().code());
				if (current == null) {
					return null;
				}
				used.put(name, old);
				if (!current.id().equals(old.id())) {
					changes.add(new Change(i, name, old.version(), current.rule().name(), current.version()));
				}
			}
		}
		var projection = changes.isEmpty() ? live : live.withCatalog(new Catalog(sheet.registry(), List.copyOf(used.values())));
		return sheet.tiles().stream().allMatch(projection::visible) ? new View(projection, changes) : null;
	}

	record Index(Map<String, String> ids) {
	}

	record Change(int index, String name, int version, String current, int latest) {
	}

	record View(BoardProjection projection, List<Change> changes) {
		Intent intent(int index, Intent original, boolean upgrade) {
			var change = changes.stream().filter(c -> c.index() == index).findFirst();
			if (change.isEmpty()) {
				return original;
			}
			conflict(upgrade, "请先对比指标口径，再使用新版编辑");
			var q = original.query();
			return new Intent(new Parsed(change.get().current(), q.group(), q.op(), q.hits(), q.condition(),null,q.column()), original.filters());
		}
	}
}
