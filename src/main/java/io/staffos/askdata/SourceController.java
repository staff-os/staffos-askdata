
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import static io.staffos.askdata.Store.hash;
import static io.staffos.askdata.Store.id;
import static io.staffos.askdata.Store.permit;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.Connections.Column;
import io.staffos.askdata.Connections.Control;
import io.staffos.askdata.Connections.Input;
import io.staffos.askdata.Connections.Snapshot;
import io.staffos.askdata.Connections.Table;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class SourceController {
	final Store store;
	final Connections conn;
	final Access access;
	final TransactionTemplate tx;
	final Datasets datasets;

	SourceController(Store store, Connections conn, Access access, TransactionTemplate tx, Datasets datasets) {
		this.datasets = datasets;
		this.store = store;
		this.conn = conn;
		this.access = access;
		this.tx = tx;
	}

	static Info info(Snapshot s) {
		return new Info(s.id(), s.source(), s.batch(), s.digest(), s.control());
	}

	static void manage(Actor a) {
		permit(fullScope(a));
	}

	static boolean fullScope(Actor a) {
		return fullScope(a.policy());
	}

	static boolean fullScope(Access.Policy p) {
		return p.domains() == null && p.regions().containsAll(Access.REGIONS) && p.channel() && p.metrics().containsAll(Access.METRICS) && p.minGroup() == 0;
	}

	@GetMapping("/sources")
	Object sources(HttpServletRequest r) {
		var a = access.actor(r, "source:read");
		manage(a);
		var directory = datasets.directory(a);
		var folders = new SourceFolders(store, a).read();
		var catalog = new HashMap<String, Object>(Map.of("diagnostics",
			a.has("source:test") ? store.all(a.tenant(), SourceDiagnosis.KIND, SourceDiagnosis.Result.class) : List.of(), "readerSelection",
			Boolean.TRUE.equals(r.getAttribute("staffDirectory")) || a.has("access:read"), "datasets", directory.datasets(), "usage", directory.usage(),
			"schemas", DatasetSchema.directory(store, a.tenant(), a.uid(), directory.datasets()), "connections", conn.choices(a.tenant()), "sources",
			store.all(a.tenant(), "source", Source.class), "fields", Connections.FIELDS, "bindings", store.all(a.tenant(), "binding", Binding.class),
			"mappingDrafts", a.has("source:manage") && a.has("source:inspect") ? store.all(a.tenant(), "sourceMapping", MappingDraft.class) : List.of()));
		catalog.put("folders", folders);
		new SourceProperties(a, store, r).list(catalog);
		access.confirm(r, a);
		return catalog;
	}

	@PostMapping("/sources/test")
	Object test(@RequestBody Input input, HttpServletRequest r) {
		var a = access.actor(r, "source:test");
		manage(a);
		if (input.direct() != null) {
			a.require("source:manage");
			a.require("source:inspect");
			var draft = conn.direct.prepare(a.tenant(), input.source() == null ? id() : input.source(), input.direct(), null);
			var objects = conn.discover(conn.direct.resolve(a.tenant(), draft));
			access.confirm(r, a);
			return Map.of("status", "ok", "objects", objects);
		}
		boolean file = "csv".equals(input.ref());
		var table = conn.read(a.tenant(), input, file);
		check(!file || !table.rows().isEmpty(), "文件只有表头，请添加数据行");
		access.confirm(r, a);
		if (!file) {
			return Map.of("status", "ok", "columns", table.columns().size());
		}
		// 文件预检只返回数量，避免在连接测试结果中回显原始单元格。
		var populated = new boolean[table.columns().size()];
		int blanks = 0;
		int emptyColumns = populated.length;
		for (var row : table.rows()) {
			for (int i = 0; i < populated.length; i++) {
				if (row.get(i).isBlank()) {
					blanks++;
				} else if (!populated[i]) {
					populated[i] = true;
					emptyColumns--;
				}
			}
		}
		return Map.of("status", "ok", "columns", populated.length, "rows", table.rows().size(), "blanks", blanks, "emptyColumns", emptyColumns);
	}

	@PostMapping("/sources/metadata")
	Object metadata(@RequestBody Input input, @RequestParam(defaultValue = "false") boolean withTypes, HttpServletRequest r) {
		var a = access.actor(r, "source:inspect");
		manage(a);
		Table table;
		if (input.direct() == null) {
			table = conn.read(a.tenant(), input, false);
		} else {
			a.require("source:manage");
			a.require("source:test");
			check(input.ref() == null && input.file() == null && input.object() != null && !input.object().isBlank(), "请选择直连对象");
			// 临时探查不保存凭据，重新检查对象可见性，不能信任浏览器中的旧目录。
			var draft = conn.direct.prepare(a.tenant(), input.source() == null ? id() : input.source(), input.direct(), input.object());
			var spec = conn.direct.resolve(a.tenant(), draft);
			check(conn.discover(spec).contains(input.object()), "该对象已不可见，请重新测试连接");
			table = conn.readObject(spec, input.object(), false);
		}
		access.confirm(r, a);
		return withTypes ? table.describe() : table.columns();
	}

	@PostMapping(value = "/sources/preview", params = "profile=true")
	Object profile(@RequestBody SourceProfile.Request request, HttpServletRequest r) {
		var a = access.actor(r, "source:preview");
		manage(a);
		a.require("source:read");
		a.require("source:inspect");
		var keys = request.validate();
		var source = store.need(a.tenant(), "source", request.source(), Source.class);
		conflict(!source.paused() && request.revision() == source.revision(), "连接已变更或暂停，请刷新连接");
		check("csv".equals(source.ref()) == (request.file() != null), "文件连接请提供 CSV，数据库连接请勿上传文件");
		var input = new Input(source.ref(), source.object(), request.file(), null, source.id());
		var report = SourceProfile.inspect(conn.read(a.tenant(), input, true), keys);
		access.confirm(r, a);
		conflict(source.equals(store.need(a.tenant(), "source", source.id(), Source.class)), "连接已变更，请重新检查");
		return report;
	}

	@PostMapping("/sources/preview")
	Object preview(@RequestBody Input input, HttpServletRequest r) {
		var a = access.actor(r, "source:preview");
		manage(a);
		var table = conn.read(a.tenant(), input, true);
		var sample = table.rows().stream().limit(5).map(row -> row.stream().map(x -> x == null ? "空" : "***").toList()).toList();
		access.confirm(r, a);
		return Map.of("sample", sample, "count", table.rows().size(), "columns", table.columns().stream().map(Column::name).toList());
	}

	@PostMapping(value = "/sources", params = "objects")
	Object objects(@RequestParam String objects, @RequestBody SourceBatch.Request request, HttpServletRequest r) {
		var actor = access.actor(r, "source:manage");
		manage(actor);
		actor.require("source:read");
		actor.require("source:test");
		actor.require("source:inspect");
		SourceBatch.validate(request, objects);
		long t = actor.tenant();
		var origin = SourceBatch.origin(conn, t, store.need(t, "source", request.source(), Source.class), request.revision());
		var tables = SourceBatch.visible(origin, conn);
		if ("list".equals(objects)) {
			var existing = SourceBatch.existing(origin, store);
			existing.keySet().retainAll(new HashSet<>(tables));
			access.confirm(r, actor);
			return Map.of("objects", tables, "existing", existing);
		}
		if ("fields".equals(objects)) {
			check(tables.contains(request.object()), "对象不可见，请刷新目录");
			var columns = conn.readObject(origin.spec(), request.object(), false).describe();
			access.confirm(r, actor);
			return columns;
		}
		SourceBatch.checkAvailable(origin, store, request.items());
		for (var item : request.items()) {
			check(tables.contains(item.object()), "对象不可见，请刷新目录");
			conn.readObject(origin.spec(), item.object(), false);
		}
		access.confirm(r, actor);
		// 源库探查在事务外完成。提交时重新锁定并核对原配置，独立写入每张表的新连接。
		synchronized (this) {
			return tx.execute(status -> {
				var live = SourceBatch.origin(conn, t, lockedSource(t, request.source()), request.revision());
				conflict(live.equals(origin), "原连接配置已变化，请重新核对表目录");
				SourceBatch.checkAvailable(live, store, request.items());
				return request.items().stream().map(item -> {
					var key = id();
					var saved = live.direct() == null ? null
						: conn.direct.prepare(t, key, new DirectConnections.Draft(live.direct().endpoint(), live.spec().password()), item.object());
					var change = new Change("save", null, item.name(), live.source().ref(), item.object(), false, 0);
					return writeSource(change, actor, false, key, saved);
				}).toList();
			});
		}
	}

	@PostMapping(value = "/sources", params = { "folders=true", "!objects", "!credentials" })
	SourceFolders.Tree folders(@RequestBody SourceFolders.Request request, HttpServletRequest r) {
		var actor = access.actor(r, "source:manage");
		manage(actor);
		actor.require("source:read");
		access.confirm(r, actor);
		try {
			return tx.execute(status -> new SourceFolders(store, actor).change(request, this));
		} catch (org.springframework.dao.DuplicateKeyException e) {
			throw new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "目录已更新，请刷新后重试");
		}
	}

	@PostMapping(value = "/sources", params = { "properties", "!folders", "!objects", "!credentials" })
	Object properties(@RequestParam String properties, @RequestBody SourceProperties.Request input, HttpServletRequest request) {
		var a = access.actor(request, "source:manage");
		a.require("source:read");
		manage(a);
		return new SourceProperties(a, store, request).handle(properties, input, this, request);
	}

	@PostMapping("/sources")
	synchronized Object change(@RequestBody Change body, HttpServletRequest r) {
		var a = access.actor(r, "source:manage");
		manage(a);
		long t = a.tenant();
		if ("mapping".equals(body.action())) {
			return saveMapping(body, a, r);
		}
		boolean delete = "delete".equals(body.action());
		String sourceId = body.id() == null ? id() : body.id();
		DirectConnections.Saved endpoint = null;
		if (!delete) {
			check("save".equals(body.action()) && body.name() != null && !body.name().isBlank() && body.name().length() <= 64
				&& List.of(0, 15, 60, 1440).contains(body.intervalMinutes()), "请填写来源名称和复核频率");
			if (body.direct() != null) {
				a.require("source:test");
				a.require("source:inspect");
				check(!body.paused(), "暂停的连接不能变更配置");
				endpoint = conn.direct.prepare(t, sourceId, body.direct(), body.object());
				var spec = conn.direct.resolve(t, endpoint);
				check(body.object() != null && conn.discover(spec).contains(body.object()), "请选择可读取的表或视图");
				conn.readObject(spec, body.object(), false);
			} else if ("csv".equals(body.ref())) {
				check(body.intervalMinutes() == 0, "文件请手动重新上传");
			} else if (!body.paused()) {
				if (body.ref() != null && body.ref().startsWith(DirectConnections.PREFIX)) {
					check(body.ref().equals(DirectConnections.PREFIX + sourceId), "直连只能用于原连接");
				}
				conn.read(t, new Input(body.ref(), body.object(), null), false);
			}
		}
		access.confirm(r, a);
		var saved = endpoint;
		return tx.execute(status -> writeSource(body, a, delete, sourceId, saved));
	}

	private MappingDraft saveMapping(Change change, Actor a, HttpServletRequest request) {
		a.require("source:inspect");
		var draft = change.draft();
		check(change.id() != null && draft != null && draft.mapping() != null && !draft.mapping().isEmpty() && change.direct() == null, "请先选择来源列");
		long tenant = a.tenant();
		var source = store.need(tenant, "source", change.id(), Source.class);
		conflict(!source.paused() && Objects.equals(change.revision(), source.revision()), "连接已变更或暂停，请重新探查");
		var input = new Input(source.ref(), source.object(), draft.file());
		var columns = conn.read(tenant, input, false).columns();
		var types = new HashMap<String, String>();
		var used = new HashSet<String>();
		for (var entry : draft.mapping().entrySet()) {
			String name = entry.getValue();
			check(Connections.FIELDS.contains(entry.getKey()) && name != null && !name.isBlank() && used.add(name), "标准字段无效或重复使用来源列");
			var col = columns.stream().filter(c -> c.name().equals(name)).findFirst();
			check(col.isPresent(), "来源列已变化，请重新探查");
			check(!"cents".equals(entry.getKey()) || !Connections.yuan(name), "请先将金额按分提供，不能直接使用元");
			types.put(entry.getKey(), col.orElseThrow().type());
		}
		access.confirm(request, a);
		// 外部库探查结束后再锁定本地连接，防止覆盖另一位管理员的修改。
		return tx.execute(status -> {
			var locked = lockedSource(tenant, source.id());
			conflict(locked.revision() == source.revision(), "连接已变更，请重新探查");
			var current = store.get(tenant, "sourceMapping", source.id(), MappingDraft.class);
			conflict(Objects.equals(current == null ? null : current.token(), draft.token()), "映射草稿已更新，请返回列表并刷新");
			var saved = new MappingDraft(source.id(), source.revision(), id(), draft.mapping(), types, Instant.now());
			store.put(tenant, "sourceMapping", source.id(), a.uid(), saved);
			return saved;
		});
	}

	Source lockedSource(long tenant, String source) {
		var matches = store.db.query("SELECT content FROM asset WHERE tenant=? AND kind='source' AND id=? FOR UPDATE",
			(row, i) -> store.json.readValue(row.getString(1), Source.class), tenant, source);
		conflict(!matches.isEmpty(), "连接已删除，请刷新列表");
		return matches.get(0);
	}

	private Object writeSource(Change body, Actor a, boolean delete, String sourceId, DirectConnections.Saved endpoint) {
		long t = a.tenant();
		Source old = null;
		if (body.id() != null) {
			old = lockedSource(t, body.id());
			SourceProperties.verify(store, t, old.id(), body.propertyToken());
			conflict(body.revision() == null || body.revision() == old.revision(), "连接已被其他人修改，请刷新后重试");
		}
		if (old != null && endpoint != null && body.direct() != null && (body.direct().password() == null || body.direct().password().isEmpty())) {
			var live = store.need(t, DirectConnections.KIND, endpoint.ref(), DirectConnections.Saved.class);
			conflict(endpoint.sealed().equals(live.sealed()), "凭据已更新，请重新测试连接");
		}
		if (old != null && (delete || body.impactStamp() != null)) {
			String stamp = datasets.usageStamp(t, sourceId);
			conflict(body.impactStamp() == null || stamp.equals(body.impactStamp()), "下游数据集已变化，请返回列表刷新后重新核对影响");
			conflict(!delete || stamp.equals("none"), "已被通用数据集引用，请先撤回相关数据集");
		}
		if (delete) {
			check(old != null, "请选择来源");

			conflict(store.all(t, "published", Info.class).stream().noneMatch(s -> s.source().equals(body.id())), "存在发布记录，只能暂停");
			clearPending(t, old.id());
			store.remove(t, DirectConnections.KIND, DirectConnections.PREFIX + old.id());
			new SourceFolders(store, a).unlink(old.id());
			store.remove(t, SourceProperties.KIND, old.id());
			store.remove(t, "source", old.id());
			store.remove(t, SourceDiagnosis.KIND, old.id());
			store.remove(t, "schedule", old.id());
			store.run(t, old.id(), "DELETED", "删除未发布连接");
			return Map.of("removed", true);
		}
		String ref = endpoint == null ? body.ref() : endpoint.ref();
		String object = "csv".equals(ref) ? "" : body.object();
		if (body.paused()) {
			check(old != null && Objects.equals(body.ref(), old.ref()) && ("csv".equals(old.ref()) || Objects.equals(object, old.object())), "暂停时不能更换来源");
		}
		Source next = new Source(sourceId, body.name().strip(), ref, object, body.paused(), body.intervalMinutes(), old == null ? 1 : old.revision() + 1);
		// 重进映射页不应使原有候选和复核计划失效。
		if ((endpoint == null || endpoint.equals(store.get(t, DirectConnections.KIND, ref, DirectConnections.Saved.class))) && old != null
			&& old.name().equals(next.name()) && old.ref().equals(next.ref()) && ("csv".equals(old.ref()) || Objects.equals(old.object(), next.object()))
			&& old.paused() == next.paused() && old.intervalMinutes() == next.intervalMinutes()) {
			return old;
		}
		String event = old == null ? "CREATED" : next.paused() ? "PAUSED" : old.paused() ? "RESUMED" : "EDITED";
		if (old != null) {
			clearPending(t, old.id());
		}
		if (endpoint != null) {
			store.put(t, DirectConnections.KIND, ref, a.uid(), endpoint);
		} else if (old != null && !old.ref().equals(ref)) {
			store.remove(t, DirectConnections.KIND, DirectConnections.PREFIX + sourceId);
		}
		store.put(t, "source", next.id(), a.uid(), next);
		store.remove(t, SourceDiagnosis.KIND, next.id());
		store.remove(t, "schedule", next.id());
		store.run(t, next.id(), event, "连接 v" + next.revision() + " · " + next.name());
		return next;
	}

	private void clearPending(long t, String source) {
		store.remove(t, "sourceMapping", source);
		for (Info item : store.all(t, "pending", Info.class)) {
			if (source.equals(item.source())) {
				store.remove(t, "pending", item.id());
				store.remove(t, "candidate", item.id());
			}
		}
	}

	@PostMapping(value = "/datasets/validate", params = "readers")
	Object readers(@RequestBody DatasetReaders.Search search, HttpServletRequest r) {
		var a = access.actor(r, "source:validate");
		Datasets.manage(a);
		var page = new DatasetReaders(access, a, r).find(search);
		access.confirm(r, a);
		return page;
	}

	@PostMapping(value = "/datasets/validate", params = { "imports=true", "!readers", "!compare" })
	Object imports(@RequestBody DatasetAppend.History request, HttpServletRequest r) {
		return datasets.imports(access.actor(r, "source:validate"), request, r);
	}

	@PostMapping(value = "/datasets/validate", params = { "compare=true", "!readers" })
	Object compare(@RequestBody DatasetDelta.Request request, HttpServletRequest r) {
		return datasets.compare(access.actor(r, "source:validate"), request, r);
	}

	@PostMapping(value = "/datasets/validate", params = { "versions", "!readers", "!imports", "!compare" })
	Object versions(@RequestParam("versions") String action, @RequestBody DatasetRestore.Request input, HttpServletRequest r) {
		return new DatasetRestore(datasets, access.actor(r, "source:validate"), input).inspect(action, r);
	}

	@PostMapping(value = "/datasets/publish", params = "versions")
	synchronized Object restore(@RequestParam("versions") String action, @RequestBody DatasetRestore.Request input, HttpServletRequest r) {
		check("restore".equals(action), "请选择历史恢复操作");
		return new DatasetRestore(datasets, access.actor(r, "source:publish"), input).restore(r);
	}

	@PostMapping("/datasets/validate")
	synchronized Object validate(@RequestBody Validate v, HttpServletRequest r) {
		var a = access.actor(r, "source:validate");
		manage(a);
		if (v.dataset() != null) {
			return datasets.preview(a, v.dataset(), r);
		}
		Info result = prepare(a.tenant(), a.uid(), v, false);
		access.confirm(r, a);
		return result;
	}

	Info prepare(long t, long user, Validate v, boolean scheduled) {
		Source source = store.need(t, "source", v.source(), Source.class);
		try {
			check(!source.paused(), "连接已暂停");
			check(v.batch() != null && v.batch().matches("[a-zA-Z0-9_.-]{1,72}"), "请使用字母、数字、点或短横线填写批次");
			Table table = conn.read(t, new Input(source.ref(), source.object(), v.file()), true);
			var rows = Connections.validated(t, table, v.mapping(), v.control());
			String digest = hash(store.json.writeValueAsString(List.of(v.control(), rows)));
			String key = hash(source.id() + ":" + v.batch());
			Snapshot snap = new Snapshot(key, source.id(), v.batch(), digest, v.control(), rows);
			Info old = store.get(t, "published", key, Info.class);
			conflict(old == null || digest.equals(old.digest()), "已发布批次内容不同，请新建批次");
			Candidate candidate = store.get(t, "candidate", key, Candidate.class);
			conflict(candidate == null || digest.equals(candidate.snapshot().digest()), "该批次已有不同候选数据，请更换批次号");
			var binding = new Binding(source.id(), table.columns(), v.mapping() == null ? Map.of() : v.mapping());
			var previous = store.get(t, "binding", source.id(), Binding.class);
			if (previous != null) {
				var types = new HashMap<String, String>();
				table.columns().forEach(col -> types.put(col.name(), col.type()));
				for (Column col : previous.columns()) {
					conflict(!types.containsKey(col.name()) || col.type().equals(types.get(col.name())), "字段类型变化，请新建连接复核映射");
				}
			}
			if (scheduled) {
				conflict(old != null, "复核批次尚未发布");
				store.run(t, source.id(), "VERIFIED", v.batch() + " · 已与发布快照核对");
			} else {
				tx.executeWithoutResult(status -> {
					store.put(t, "candidate", key, user, new Candidate(snap, source.revision(), binding.mapping(), binding.columns()));
					store.put(t, "pending", key, user, info(snap));
					store.run(t, source.id(), "READY", v.batch() + " · " + rows.size() + " 行对账通过");
				});
			}
			return info(snap);
		} catch (ResponseStatusException e) {
			store.run(t, source.id(), "FAILED", Objects.toString(e.getReason(), "无法读取"));
			throw e;
		}
	}

	@PostMapping("/datasets/publish")
	synchronized Object publish(@RequestBody Publish p, HttpServletRequest r) {
		Actor a = access.actor(r, "source:publish");
		if (p.dataset() != null) {
			check(!p.rollback(), "数据集请求不能同时回退销售批次");
			check(p.operation() == null || "publish".equals(p.operation()) || "withdraw".equals(p.operation()), "未知的数据集操作");
			return datasets.publish(a, p.dataset(), "withdraw".equals(p.operation()), r);
		}
		manage(a);
		long t = a.tenant();
		access.confirm(r, a);
		return tx.execute(status -> {
			Snapshot s;
			if (p.rollback()) {
				s = store.need(t, "snapshot", p.id(), Snapshot.class);
				store.need(t, "published", p.id(), Info.class);
			} else {
				Candidate c = store.need(t, "candidate", p.id(), Candidate.class);
				s = c.snapshot();
				Source src = lockedSource(t, s.source());
				conflict(!src.paused() && src.revision() == c.revision(), "连接版本已变化，请重新对账");
				store.put(t, "snapshot", p.id(), a.uid(), s);
				store.put(t, "published", p.id(), a.uid(), info(s));
				conflict(c.columns() != null, "请先复核字段映射");
				var binding = new Binding(src.id(), c.columns(), c.mapping());
				store.put(t, "binding", src.id(), a.uid(), binding);
				var draft = store.get(t, "sourceMapping", src.id(), MappingDraft.class);
				if (draft != null && Connections.FIELDS.stream().allMatch(key -> binding.mapping().getOrDefault(key, key).equals(draft.mapping().get(key)))) {
					store.remove(t, "sourceMapping", src.id());
				}
				var frozen = store.get(t, "snapshotBinding", s.id(), Binding.class);
				conflict(frozen == null
					|| Connections.FIELDS.stream().allMatch(key -> frozen.mapping().getOrDefault(key, key).equals(binding.mapping().getOrDefault(key, key))),
					"已发布批次的映射不可修改，请使用新批次");
				if (frozen == null) {
					store.put(t, "snapshotBinding", s.id(), a.uid(), binding);
				}
				if (src.intervalMinutes() > 0) {
					var v = new Validate(src.id(), null, s.batch(), c.mapping(), s.control());
					store.put(t, "schedule", src.id(), a.uid(), new Schedule(v, c.revision(), Instant.now().plusSeconds(src.intervalMinutes() * 60L)));
				}
				store.remove(t, "candidate", p.id());
				store.remove(t, "pending", p.id());
			}
			store.put(t, "active", "sales", a.uid(), info(s));
			store.run(t, s.source(), p.rollback() ? "ROLLBACK" : "PUBLISHED", s.batch());
			return info(s);
		});
	}

	@Scheduled(fixedDelay = 60000)
	synchronized void refresh() {
		var list = store.db.queryForList("SELECT DISTINCT tenant FROM asset WHERE kind='schedule'", Long.class);
		for (long t : list) {
			for (var job : store.all(t, "schedule", Schedule.class)) {
				var input = job.input();
				if (job.next().isAfter(Instant.now())) {
					continue;
				}
				var src = store.get(t, "source", input.source(), Source.class);
				if (src == null || src.paused() || src.revision() != job.revision()) {
					continue;
				}
				// 同一控制单只复核原批次，源数据或窗口变化必须由管理员提交新控制单。
				try {
					prepare(t, 0, input, true);
				} catch (ResponseStatusException ignored) {
					// 失败已记录，保留上一发布版。
				}
				store.put(t, "schedule", src.id(), 0, new Schedule(input, src.revision(), Instant.now().plusSeconds(src.intervalMinutes() * 60L)));
			}
		}
	}

	@GetMapping("/sync-runs")
	Object runs(HttpServletRequest r) {
		var a = access.actor(r, "source:history");
		manage(a);
		long t = a.tenant();
		var result = new HashMap<String, Object>();
		String source = r.getParameter("source");
		if (source != null) {
			store.need(t, "source", source, Source.class);
		}
		result.put("pending", store.all(t, "pending", Info.class).stream().filter(v -> source == null || source.equals(v.source())).toList());
		result.put("history", store.all(t, "published", Info.class).stream().filter(v -> source == null || source.equals(v.source())).toList());
		result.put("active", store.get(t, "active", "sales", Info.class));
		String sql = "SELECT source_id,status,detail,happened FROM sync_run WHERE tenant=?";
		result.put("runs", source == null ? store.db.queryForList(sql + " ORDER BY seq DESC LIMIT 50", t)
			: store.db.queryForList(sql + " AND source_id=? ORDER BY seq DESC LIMIT 50", t, source));
		if (source == null) {
			result.put("latest", store.db.queryForList(sql + " AND seq IN (SELECT MAX(seq) FROM sync_run WHERE tenant=? GROUP BY source_id)", t, t));
			// 凭据和属性维护不代表业务复核成功，目录继续显示此前的真实复核状态。
			result.put("states", store.db.queryForList(
				sql + " AND seq IN (SELECT MAX(seq) FROM sync_run WHERE tenant=? AND status NOT IN ('CREDENTIALS','PROPERTIES') GROUP BY source_id)", t, t));
			var upcoming = new HashMap<String, Instant>();
			for (var job : store.all(t, "schedule", Schedule.class)) {
				upcoming.put(job.input().source(), job.next());
			}
			result.put("upcoming", upcoming);
		}
		access.confirm(r, a);
		return result;
	}

	record Source(String id, String name, String ref, String object, boolean paused, int intervalMinutes, int revision) {
	}

	record Change(String action, String id, String name, String ref, String object, boolean paused, int intervalMinutes, Integer revision, DirectConnections.Draft direct, MappingInput draft, String impactStamp, String propertyToken) {
        Change(String action, String id, String name, String ref, String object, boolean paused, int intervalMinutes, Integer revision, DirectConnections.Draft direct, MappingInput draft, String impactStamp) {
            this(action,id,name,ref,object,paused,intervalMinutes,revision,direct,draft,impactStamp,null);
        }

        Change(String action, String id, String name, String ref, String object, boolean paused, int intervalMinutes, Integer revision, DirectConnections.Draft direct, MappingInput draft) {
            this(action,id,name,ref,object,paused,intervalMinutes,revision,direct,draft,null);
        }

        Change(String action, String id, String name, String ref, String object, boolean paused, int intervalMinutes, Integer revision, DirectConnections.Draft direct) {
            this(action, id, name, ref, object, paused, intervalMinutes, revision, direct, null);
        }

        Change(String action, String id, String name, String ref, String object, boolean paused, int intervalMinutes, Integer revision) {
            this(action, id, name, ref, object, paused, intervalMinutes, revision, null);
        }

        Change(String action, String id, String name, String ref, String object, boolean paused, int intervalMinutes) {
            this(action,id,name,ref,object,paused,intervalMinutes,null);
        }
	}

	record MappingInput(String token, String file, Map<String, String> mapping) {
	}

	record MappingDraft(String source, int revision, String token, Map<String, String> mapping, Map<String, String> types, Instant savedAt) {
	}

	record Validate(String source, String file, String batch, Map<String, String> mapping, Control control,Datasets.Build dataset) {
        Validate(String source,String file,String batch,Map<String,String> mapping,Control control) {
            this(source,file,batch,mapping,control,null);
        }
	}

	record Binding(String source, List<Column> columns, Map<String, String> mapping) {
	}

	record Candidate(Snapshot snapshot, int revision, Map<String, String> mapping, List<Column> columns) {
	}

	record Publish(String id, boolean rollback, Datasets.Build dataset, String operation) {
	}

	record Info(String id, String source, String batch, String digest, Control control) {
	}

	record Schedule(Validate input, int revision, Instant next) {
	}
}
