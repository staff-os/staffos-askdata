
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.id;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Connections.Snapshot;
import io.staffos.askdata.Definitions.Version;
import io.staffos.askdata.Sales.Context;
import io.staffos.askdata.Sales.Plan;
import io.staffos.askdata.SourceController.Info;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class Boards {
	private final Store store;
	private final Access access;
	private final Definitions defs;
	private final Sales sales;

	Boards(Store store, Access access, Definitions defs, Sales sales) {
		this.store = store;
		this.access = access;
		this.defs = defs;
		this.sales = sales;
	}

	// 兼容单组件历史作品，指标和快照只能从本人查询上下文或本人保存的作品取得。
	static List<Widget> panels(Board b) {
		return b.widgets() == null ? List.of(new Widget(b.plan(), b.version(), b.chart(), layout(b.layout()))) : b.widgets();
	}

	static String layout(String layout) {
		return layout == null ? "chartFirst" : layout;
	}

	static int revision(Board b) {
		return b.revision() == null ? 1 : b.revision();
	}

	static String family(Board b) {
		return b.family() == null ? b.id() : b.family();
	}

	static Widget at(Board b, int index) {
		var items = panels(b);
		check(index >= 0 && index < items.size(), "组件编号无效");
		return items.get(index);
	}

	static boolean canReview(Actor a, Board b) {
		return a.policy().domains() == null && a.has("board:review") && b.owner() != a.uid() && "待复核".equals(b.state())
			&& a.policy().regions().containsAll(Access.REGIONS) && a.policy().metrics().containsAll(Access.METRICS) && a.policy().channel()
			&& a.policy().minGroup() == 0;
	}

	static boolean permitted(Actor a, Plan p) {
		return (p.region() == null || a.policy().regions().contains(p.region()))
			&& (a.policy().channel() || p.channel() == null && !List.of("channel", "both").contains(p.group()));
	}

	boolean visible(Actor a, Widget w) {
		if (!permitted(a, w.plan())) {
			return false;
		}
		if (w.version().isEmpty()) {
			return a.policy().metrics().contains(w.plan().metric());
		}
		var v = store.need(a.tenant(), "rule", w.version(), Version.class);
		return v.rule().key().equals(w.plan().metric()) && defs.visible(a, v);
	}

	boolean visible(Actor a, Board b) {
		return (b.owner() == a.uid() || b.shared() || canReview(a, b)) && panels(b).stream().allMatch(w -> visible(a, w));
	}

	@GetMapping("/boards")
	Object list(HttpServletRequest r) {
		var a = access.actor(r, "board:read");
		var all = store.all(a.tenant(), "board", Board.class);
		var latest = new HashMap<String, Integer>();
		for (var b : all) {
			if (b.owner() == a.uid()) {
				latest.merge(family(b), revision(b), Math::max);
			}
		}
		var items = all.stream().filter(b -> visible(a, b)).map(b -> {
			var meta = new HashMap<String, Object>();
			meta.put("id", b.id());
			meta.put("title", b.title());
			meta.put("series", Store.hash(a.tenant() + "/" + family(b)));
			meta.put("chart", b.chart());
			meta.put("layout", layout(b.layout()));
			meta.put("shared", b.shared());
			meta.put("reviewable", canReview(a, b));
			meta.put("state", b.state() == null ? (b.shared() ? "已共享" : "私有") : b.state());
			meta.put("revision", revision(b));
			meta.put("owned", b.owner() == a.uid());
			meta.put("latest", b.owner() == a.uid() && latest.get(family(b)) == revision(b));
			meta.put("size", panels(b).size());
			if (a.has("definition:read")) {
				meta.put("metrics",
					panels(b).stream()
						.map(w -> w.plan().metric() + "@" + (w.version().isEmpty() ? 1 : store.need(a.tenant(), "rule", w.version(), Version.class).version()))
						.toList());
			}
			return meta;
		}).toList();
		access.confirm(r, a);
		return items;
	}

	private Part resolve(Actor a, Input input) {
		check(input != null && (input.parent() != null) != (input.board() != null), "组件必须引用一条查询或已保存组件");
		check(input.chart() != null && List.of("bar", "line", "table", "card").contains(input.chart()), "图表类型无效");
		check(List.of("chartFirst", "tableFirst", "side").contains(layout(input.layout())), "看板布局无效");
		Widget w;
		String snapshot;
		if (input.parent() != null) {
			var c = sales.prior(a, input.parent());
			w = new Widget(c.plan(), c.version(), input.chart(), layout(input.layout()));
			snapshot = c.snapshot();
		} else {
			a.require("board:read");
			var b = store.need(a.tenant(), "board", input.board(), Board.class);
			permit(b.owner() == a.uid() && visible(a, b));
			var copy = at(b, input.index() == null ? 0 : input.index());
			w = new Widget(copy.plan(), copy.version(), input.chart(), layout(input.layout()));
			snapshot = b.snapshot();
		}
		permit(visible(a, w));
		return new Part(snapshot, w);
	}

	@PostMapping("/boards")
	@Transactional
	Object save(@RequestBody Save request, HttpServletRequest r) {
		var a = access.actor(r, "board:edit");
		a.require("query:run");
		defs.lock(a.tenant());
		if (request.withdraw() != null) {
			var old = store.need(a.tenant(), "board", request.withdraw(), Board.class);
			permit(old.owner() == a.uid());
			conflict(old.shared() || "待复核".equals(old.state()), "作品未共享或已撤回");
			access.confirm(r, a);
			return state(old, a, false, "已撤回");
		}
		check(request.title() != null && !request.title().isBlank() && request.title().length() <= 50, "请检查看板名称");
		if (Boolean.TRUE.equals(request.shared())) {
			a.require("source:publish");
		}
		var inputs = request.widgets();
		if (inputs == null) {
			inputs = List.of(new Input(request.parent(), null, null, request.chart(), request.layout()));
		} else {
			check(request.parent() == null, "请勿混用单条和批量保存");
		}
		check(!inputs.isEmpty() && inputs.size() <= 8, "请选择 1 至 8 个组件");
		var parts = inputs.stream().map(input -> resolve(a, input)).toList();
		var snapshot = parts.get(0).snapshot();
		conflict(parts.stream().allMatch(x -> x.snapshot().equals(snapshot)), "组件来自不同批次，请在同一数据快照下重新查询");
		var widgets = parts.stream().map(Part::widget).toList();
		var head = widgets.get(0);
		var key = id();
		var root = key;
		int rev = 1;
		if (request.baseId() != null) {
			var base = store.need(a.tenant(), "board", request.baseId(), Board.class);
			permit(base.owner() == a.uid() && visible(a, base));
			conflict(store.all(a.tenant(), "board", Board.class).stream().noneMatch(x -> family(x).equals(family(base)) && revision(x) > revision(base)),
				"已有新版，请刷新后再编辑");
			root = family(base);
			rev = revision(base) + 1;
		}
		var next = new Board(key, request.title().strip(), a.uid(), head.plan(), snapshot, head.version(), head.chart(), false,
			Boolean.TRUE.equals(request.shared()) ? "待复核" : "私有", null, null, head.layout(), widgets, root, rev);
		access.confirm(r, a);
		store.put(a.tenant(), "board", key, a.uid(), next);
		return next;
	}

	Board state(Board b, Actor a, boolean shared, String status) {
		var next = new Board(b.id(), b.title(), b.owner(), b.plan(), b.snapshot(), b.version(), b.chart(), shared, status, Long.toString(a.uid()),
			Instant.now(), b.layout(), panels(b), family(b), revision(b));
		store.put(a.tenant(), "board", b.id(), b.owner(), next);
		store.put(a.tenant(), "boardReview", id(), a.uid(), Map.of("id", b.id(), "revision", revision(b), "state", status, "time", next.reviewed()));
		return next;
	}

	@PostMapping("/boards/review")
	@Transactional
	Object review(@RequestBody Review input, HttpServletRequest r) {
		var a = access.actor(r, "board:review");
		SourceController.manage(a);
		defs.lock(a.tenant());
		var b = store.need(a.tenant(), "board", input.id(), Board.class);
		permit(a.uid() != b.owner());
		check(input.approve() != null, "请选择复核结果");
		conflict("待复核".equals(b.state()), "当前看板未申请共享");
		if (input.approve()) {
			permit(visible(a, b));
		}
		access.confirm(r, a);
		return state(b, a, input.approve(), input.approve() ? "已共享" : "已退回");
	}

	static Plan filtered(Plan p, Render input, boolean channel, boolean region) {
		check(input.region() == null || p.region() == null || input.region().equals(p.region()), "区域与组件的固定条件冲突，请清除筛选");
		check(input.channel() == null || p.channel() == null || input.channel().equals(p.channel()), "渠道与组件的固定条件冲突，请清除筛选");
		if (input.region() == null && input.channel() == null) {
			return p;
		}
		var area = input.region() == null ? p.region() : input.region();
		var source = input.channel() == null ? p.channel() : input.channel();
		var group = p.group();
		// 只展开被选中的分组。固定筛选不被覆盖，月度趋势和指标卡的原始合计保持不变。
		if (List.of("region", "channel", "both").contains(group)) {
			if (area != null && source != null) {
				group = "total";
			} else if (area != null && channel) {
				group = "channel";
			} else if (source != null && region) {
				group = "region";
			}
		}
		return new Plan(p.metric(), group, area, source);
	}

	@PostMapping("/boards/render")
	Object render(@RequestBody Render input, HttpServletRequest r) {
		var a = access.actor(r, "board:render");
		a.require("query:run");
		a.require("board:read");
		var b = store.need(a.tenant(), "board", input.id(), Board.class);
		permit(visible(a, b));
		var snapshot = store.need(a.tenant(), "snapshot", b.snapshot(), Snapshot.class);
		var rows = new ArrayList<Map<String, Object>>();
		boolean resume = Boolean.TRUE.equals(input.resume());
		int index = input.index() == null ? 0 : input.index();
		var selected = at(b, index);
		var items = resume ? List.of(selected) : panels(b);
		for (var w : items) {
			var v = w.version().isEmpty() ? null : store.need(a.tenant(), "rule", w.version(), Version.class);
			boolean channels = a.policy().channel() && (v == null || v.axes().contains("channel"));
			var plan = filtered(w.plan(), input, channels, v == null || v.axes().contains("region"));
			var result = resume ? Sales.compute(snapshot, a, plan, v) : Sales.board(snapshot, a, plan, v);
			result.put("chart", w.chart());
			result.put("layout", w.layout());
			rows.add(result);
		}
		// 任一组件失败或在途撤权时，不返回局部结果。
		access.confirm(r, a);
		var fresh = store.need(a.tenant(), "board", b.id(), Board.class);
		permit(visible(a, fresh));
		var response = new HashMap<>(rows.get(0));
		response.put("revision", revision(b));
		if (resume) {
			var active = store.need(a.tenant(), "active", "sales", Info.class);
			conflict(active.id().equals(b.snapshot()), "看板批次与当前批次不同，不能继续追问");
			if (!selected.version().isEmpty()) {
				conflict(selected.version().equals(store.need(a.tenant(), "activeRule", selected.plan().metric(), Version.class).id()), "口径已变化，不能继续追问");
			}
			var token = id();
			store.put(a.tenant(), "context", token, a.uid(),
				new Context(a.uid(), a.version(), b.snapshot(), (Plan) response.get("plan"), selected.version(), System.currentTimeMillis() + 900000, null));
			response.put("id", token);
		} else if (rows.size() > 1) {
			response.put("widgets", rows);
		}
		return response;
	}

	record Widget(Plan plan, String version, String chart, String layout) {
	}

	record Part(String snapshot, Widget widget) {
	}

	record Board(String id, String title, long owner, Plan plan, String snapshot, String version, String chart, boolean shared, String state, String reviewer,
		Instant reviewed, String layout, List<Widget> widgets, String family, Integer revision) {
	}

	record Input(String parent, String board, Integer index, String chart, String layout) {
	}

	record Save(String parent, String title, String chart, Boolean shared, String layout, List<Input> widgets, String baseId, String withdraw) {
	}

	record Review(String id, Boolean approve) {
	}

	record Render(String id, String region, String channel, Boolean resume, Integer index) {
	}
}
