
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Datasets.Frame;
import io.staffos.askdata.Datasets.Selection;
import io.staffos.askdata.DialogueParser.Intent;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DatasetBoards {
	private static final String KIND = "datasetBoard";
	private static final String PENDING = "待复核";
	private static final String SHARED = "已共享";
	private final Store store;
	private final Access access;
	private final Datasets datasets;
	private final DatasetDialogue dialogue;

	DatasetBoards(Store store, Access access, Datasets datasets, DatasetDialogue dialogue) {
		this.store = store;
		this.access = access;
		this.datasets = datasets;
		this.dialogue = dialogue;
	}

	private BoardProjection projection(Actor a, Frame f) {
		return new BoardProjection(f, datasets.snapshot(a, f), dialogue);
	}

	// 看板写操作按数据集串行，与重新发布使用同一把锁，无需销售批次。
	private void lock(Actor a, String dataset) {
		conflict(!store.db.queryForList("SELECT id FROM asset WHERE tenant=? AND kind=? AND id=? FOR UPDATE", String.class, a.tenant(), Datasets.HEAD, dataset)
			.isEmpty(), "数据集不存在");
	}

	private Frame open(Actor a, String id, Selection pick) {
		a.require("board:read");
		a.require("query:run");
		check(pick != null && id.equals(pick.id()), "请确认看板所属数据集");
		var f = datasets.open(a, pick);
		conflict(f.book().id().equals(pick.vocabulary()) && f.registry().id().equals(pick.indicators()), "数据目录已变化，请刷新");
		return f;
	}

	private boolean reviewable(Actor a, Sheet s, Frame f) {
		return s.owner() != a.uid() && PENDING.equals(s.state()) && a.has("board:review") && SourceController.fullScope(a) && !f.scope().limited();
	}

	private BoardBindings.View visible(Actor a, Sheet s, BoardBindings bindings, Frame f) {
		return s.owner() == a.uid() || SHARED.equals(s.state()) || reviewable(a, s, f) ? bindings.resolve(s) : null;
	}

	private List<Sheet> all(Actor a, String dataset) {
		return store.all(a.tenant(), KIND, Sheet.class).stream().filter(s -> s.dataset().equals(dataset)).toList();
	}

	@GetMapping(value = "/boards", params = "dataset")
	Object list(@RequestParam("dataset") String id, HttpServletRequest req) {
		var a = access.actor(req, "board:read");
		var f = datasets.current(a, id);
		var bindings = new BoardBindings(store, a.tenant(), projection(a, f));
		var all = all(a, id);
		List<Entry> entries = new ArrayList<>();
		int barrier = BoardRenewal.author(a, f) ? Datasets.barrier(store, a, f.head()) : Integer.MAX_VALUE;
		for (var s : all) {
			boolean owned = s.owner() == a.uid();
			var view = visible(a, s, bindings, f);
			boolean active = view != null;
			if (!active && (!owned || f.scope().limited())) {
				continue;
			}
			boolean latest = owned && all.stream().noneMatch(n -> n.series().equals(s.series()) && n.revision() > s.revision());
			entries.add(new Entry(s.id(), s.title(), Store.hash(s.series()), s.version(), s.revision(), s.state(), s.tiles().size(), owned, latest,
				active && reviewable(a, s, f), active, s.time(), active ? view.changes().size() : 0,
				latest && !active && s.version() > barrier && BoardRenewal.changed(s, f)));
		}
		entries.sort(Comparator.comparing(Entry::time).reversed());
		datasets.confirm(a, f, req);
		return entries;
	}

	private Sheet get(Actor a, String id) {
		check(id != null && !id.isBlank(), "请选择作品");
		return store.need(a.tenant(), KIND, id, Sheet.class);
	}

	private static String title(String value) {
		check(value != null && !value.isBlank() && value.length() <= 50, "请填写不超过 50 字的标题");
		return value.strip();
	}

	private List<Tile> tiles(Actor a, BoardProjection p, Request input) {
		var inputs = input.widgets();
		var bindings = new BoardBindings(store, a.tenant(), p);
		check(inputs != null && !inputs.isEmpty() && inputs.size() <= 8, "请选择 1 至 8 个组件");
		var result = new ArrayList<Tile>();
		for (var w : inputs) {
			check(w != null && (w.turn() != null) != (w.board() != null), "每个组件应来自一条历史或本人作品");
			check(w.chart() != null && List.of("card", "bar", "line", "table").contains(w.chart()) && List.of(4, 6, 8, 12).contains(w.width()), "请检查组件类型和宽度");
			Intent intent;
			if (w.turn() != null) {
				intent = dialogue.previous(a, p.frame, w.turn()).intent();
			} else {
				var source = get(a, w.board());
				permit(source.owner() == a.uid());
				var view = bindings.resolve(source);
				permit(view != null);
				check(w.index() != null && w.index() >= 0 && w.index() < source.tiles().size(), "组件不存在");
				intent = view.intent(w.index(), source.tiles().get(w.index()).intent(),
					Boolean.TRUE.equals(input.upgrade()) && source.id().equals(input.base()));
			}
			var group = intent.query().group();
			check(!group.isEmpty() || "card".equals(w.chart()), "未分组的查询只能使用指标卡");
			String drill = w.drill() == null ? "" : w.drill();
			if (w.display() != null) {
				check(!"card".equals(w.chart()), "指标卡不能设置分组排序");
				w.display().validate();
			}
			// 保存时由组件展示配置接管排名，避免修改组件后继续使用原问题的排名。
			var tile = new Tile(title(w.title()), w.chart(), w.width(), drill, new Intent(intent.query(), intent.filters()), w.display(),
				w.levels() == null || w.levels().isEmpty() ? null : w.levels());
			BoardDrill.validate(tile);
			check(p.visible(tile), "组件或下钻维度不可用");
			result.add(tile);
		}
		return result;
	}

	private BoardProjection.Output calculate(BoardProjection p, List<Tile> tiles, Map<String, String> filters, BoardCascade.Input cascade) {
		var output = p.render(tiles, filters == null ? Map.of() : filters, cascade);
		for (var w : tiles) {
			check(w.drill().isEmpty() || BoardDrill.path(w).stream().allMatch(output.controls()::containsKey), "下钻路径需使用所有组件共同支持的维度");
		}
		return output;
	}

	@PostMapping(value = "/boards/render", params = { "dataset", "views=true" })
	@Transactional
	Object views(@RequestParam("dataset") String id, @RequestBody BoardViews.Input input, HttpServletRequest req) {
		var a = access.actor(req, "board:render");
		check(input.action() != null && List.of("list", "create", "rename", "update", "pin", "delete").contains(input.action()), "请选择个人视图操作");
		if (!"list".equals(input.action())) {
			lock(a, id);
		}
		var frame = open(a, id, input.dataset());
		var sheet = get(a, input.id());
		var view = visible(a, sheet, new BoardBindings(store, a.tenant(), projection(a, frame)), frame);
		permit(view != null);
		check(!PENDING.equals(sheet.state()), "复核期间请查看原始看板");
		var result = new BoardViews(store, a, sheet, view.projection()).apply(input);
		datasets.confirm(a, frame, req);
		conflict(sheet.equals(get(a, sheet.id())), "共享状态已变更，请刷新");
		return result;
	}

	@PostMapping(value = "/boards/render", params = "dataset")
	Object render(@RequestParam("dataset") String id, @RequestBody Request input, HttpServletRequest req) {
		var a = access.actor(req, "board:render");
		var f = open(a, id, input.dataset());
		var p = projection(a, f);
		Sheet saved = null;
		var changes = List.<BoardBindings.Change> of();
		List<Tile> widgets;
		if (input.id() == null) {
			a.require("board:edit");
			widgets = tiles(a, p, input);
		} else {
			saved = get(a, input.id());
			var view = visible(a, saved, new BoardBindings(store, a.tenant(), p), f);
			permit(view != null);
			p = view.projection();
			changes = view.changes();
			widgets = saved.tiles();
		}
		var output = calculate(p, widgets, input.filters(), input.cascade());
		datasets.confirm(a, f, req);
		if (saved != null) {
			conflict(saved.equals(get(a, saved.id())), "共享状态已变更，请刷新");
		}
		if (input.resume() != null) {
			int i = input.resume();
			check(saved != null && i >= 0 && i < widgets.size(), "请选择已保存组件");
			conflict(changes.stream().noneMatch(change -> change.index() == i), "历史指标暂不支持继续问数，请从新版看板发起");
			var widget = output.widgets().get(i);
			var intent = widget.intent();
			return dialogue.remember(a, f, null, new Intent(intent.query(), intent.filters(), widget.display()));
		}
		return saved == null ? output : new BoardProjection.Output(output.controls(), output.widgets(), saved.state(), changes, output.guides());
	}

	@PostMapping(value = "/boards", params = "dataset")
	@Transactional
	Object save(@RequestParam("dataset") String id, @RequestBody Request input, HttpServletRequest req) {
		var a = access.actor(req, "board:edit");
		lock(a, id);
		var f = open(a, id, input.dataset());
		if (input.withdraw() != null) {
			var old = get(a, input.withdraw());
			permit(old.dataset().equals(id) && old.owner() == a.uid());
			conflict(SHARED.equals(old.state()) || PENDING.equals(old.state()), "共享已结束");
			datasets.confirm(a, f, req);
			return transition(a, old, "已撤回");
		}
		boolean submit = Boolean.TRUE.equals(input.shared());
		if (submit) {
			a.require("source:publish");
			permit(!f.scope().limited());
		}
		var p = projection(a, f);
		var tiles = tiles(a, p, input);
		calculate(p, tiles, Map.of(), null);
		var key = Store.id();
		String series = key;
		int revision = 1;
		if (input.base() != null) {
			var previous = get(a, input.base());
			permit(previous.owner() == a.uid());
			var view = new BoardBindings(store, a.tenant(), p).resolve(previous);
			permit(view != null);
			conflict(view.changes().isEmpty() || Boolean.TRUE.equals(input.upgrade()), "基版使用历史指标，请先对比口径");
			conflict(all(a, id).stream().noneMatch(x -> x.series().equals(previous.series()) && x.revision() > previous.revision()), "已有新版，请刷新后再编辑");
			series = previous.series();
			revision = previous.revision() + 1;
		}
		return persist(a, f, key, series, revision, title(input.title()), tiles, submit, req);
	}

	private Object persist(Actor a, Frame f, String key, String series, int revision, String name, List<Tile> tiles, boolean submit, HttpServletRequest req) {
		var s = new Sheet(key, series, revision, a.uid(), name, f.head().id(), f.head().version(), f.head().digest(), f.book().id(), f.registry().id(), tiles,
			submit ? PENDING : "私有", Instant.now());
		// 时间切换不经过审批事务。保存时为过渡期目录保留完整索引，不能用个别读者裁剪后的目录覆盖。
		var active = DatasetIndicators.catalog(store, a, f.head());
		conflict(active.id().equals(f.registry().id()), "指标有效期已变化，请刷新");
		BoardBindings.archive(store, a, f.head(), active);
		datasets.confirm(a, f, req);
		store.put(a.tenant(), KIND, key, a.uid(), s);
		return Map.of("id", key, "revision", revision, "state", s.state());
	}

	@PostMapping(value = "/boards/render", params = { "dataset", "renewal" })
	@Transactional
	Object previewRenewal(@RequestParam("dataset") String id, @RequestParam("renewal") String action, @RequestBody BoardRenewal.Input input,
		HttpServletRequest req) {
		check("inspect".equals(action) || "preview".equals(action), "请选择核对或试算");
		return renewal(id, action, input, req);
	}

	@PostMapping(value = "/boards", params = { "dataset", "renewal" })
	@Transactional
	Object saveRenewal(@RequestParam("dataset") String id, @RequestParam("renewal") String action, @RequestBody BoardRenewal.Input input,
		HttpServletRequest req) {
		check("save".equals(action), "请选择保存新版");
		return renewal(id, action, input, req);
	}

	private Object renewal(String id, String action, BoardRenewal.Input input, HttpServletRequest req) {
		var a = access.actor(req, "board:edit");
		lock(a, id);
		var f = open(a, id, input.dataset());
		var old = get(a, input.id());
		permit(old.dataset().equals(id) && old.owner() == a.uid() && BoardRenewal.author(a, f));
		conflict(BoardRenewal.changed(old, f), "请选择数据集或词典已换版的作品");
		conflict(!PENDING.equals(old.state()), "请先撤回原共享申请");
		conflict(all(a, id).stream().noneMatch(s -> s.series().equals(old.series()) && s.revision() > old.revision()), "已有新版，请刷新后再编辑");
		var target = projection(a, f);
		var transfer = new BoardRenewal(store, a, target, old, input);
		var before = calculate(projection(a, transfer.prior), old.tiles(), Map.of(), null);
		if ("inspect".equals(action)) {
			datasets.confirm(a, f, req);
			return transfer.inspect(before);
		}
		var tiles = transfer.translate(target);
		var after = calculate(target, tiles, Map.of(), null);
		var report = transfer.preview(store, a, before, after);
		if ("preview".equals(action)) {
			datasets.confirm(a, f, req);
			return report;
		}
		conflict(report.stamp().equals(input.stamp()), "对账已过期，请重新核对所有组件");
		return persist(a, f, Store.id(), old.series(), old.revision() + 1, old.title(), tiles, Boolean.TRUE.equals(input.shared()), req);
	}

	@PostMapping(value = "/boards/review", params = "dataset")
	@Transactional
	Object review(@RequestParam("dataset") String id, @RequestBody Request input, HttpServletRequest req) {
		var a = access.actor(req, "board:review");
		lock(a, id);
		var f = open(a, id, input.dataset());
		var s = get(a, input.id());
		permit(a.uid() != s.owner());
		conflict(PENDING.equals(s.state()), "该版本已处理");
		var p = projection(a, f);
		permit(reviewable(a, s, f));
		var view = new BoardBindings(store, a.tenant(), p).resolve(s);
		permit(view != null);
		check(input.approve() != null, "请选择复核结果");
		if (input.approve()) {
			conflict(view.changes().isEmpty(), "指标已换版，请退回作者对比新口径后重新送审");
			calculate(p, s.tiles(), Map.of(), null);
		}
		datasets.confirm(a, f, req);
		return transition(a, s, input.approve() ? SHARED : "已退回");
	}

	private Object transition(Actor a, Sheet s, String state) {
		var next = new Sheet(s.id(), s.series(), s.revision(), s.owner(), s.title(), s.dataset(), s.version(), s.digest(), s.book(), s.registry(), s.tiles(),
			state, s.time());
		store.put(a.tenant(), KIND, s.id(), s.owner(), next);
		store.put(a.tenant(), "datasetBoardReview", Store.id(), a.uid(), Map.of("id", s.id(), "revision", s.revision(), "state", state, "time", Instant.now()));
		return Map.of("id", s.id(), "state", state);
	}

	record Sheet(String id, String series, int revision, long owner, String title, String dataset, int version, String digest, String book, String registry,
		List<Tile> tiles, String state, Instant time) {
	}

	record Display(String order, BigDecimal limit) {
		void validate() {
			check("asc".equals(order) || "desc".equals(order), "请选择数值升序或降序");
			check(limit == null || limit.signum() > 0 && limit.compareTo(BigDecimal.valueOf(100)) <= 0 && limit.stripTrailingZeros().scale() <= 0, "展示组数必须为 1 到 100 的整数");
		}
	}

	record Tile(String title, String chart, int width, String drill, Intent intent,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Display display,
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) List<String> levels) {
	}

	record Entry(String id, String title, String series, int version, int revision, String state, int size, boolean owned, boolean latest, boolean reviewable,
		boolean active, Instant time, int locked, boolean renewable) {
	}

	record Input(String turn, String board, Integer index, String title, String chart, int width, String drill, Display display, List<String> levels) {
		Input(String turn, String board, Integer index, String title, String chart, int width, String drill, Display display) {
			this(turn, board, index, title, chart, width, drill, display, null);
		}

		Input(String turn, String board, Integer index, String title, String chart, int width, String drill) {
			this(turn, board, index, title, chart, width, drill, null);
		}
	}

	record Request(Selection dataset, String id, String title, String base, Boolean shared, List<Input> widgets, Map<String, String> filters, Integer resume,
		String withdraw, Boolean approve, Boolean upgrade, BoardCascade.Input cascade) {
	}
}
