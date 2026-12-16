
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Access.Actor;
import io.staffos.askdata.DirectConnections.Draft;
import io.staffos.askdata.DirectConnections.Saved;
import io.staffos.askdata.SourceController.Source;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class SourceCredentials {
	private static final String EXPIRED = "本次验证已失效，请重新验证所选连接";
	private static final String CHANGED = "连接或凭据已变化，请返回目录刷新后重试";
	private static final int LIFETIME = 300;
	private final SourceController sources;
	private final Store store;
	private final Access access;
	private final Connections conn;
	private final Map<String, Ticket> pending = new HashMap<>();

	SourceCredentials(SourceController sources) {
		this.sources = sources;
		store = sources.store;
		access = sources.access;
		conn = sources.conn;
	}

	@PostMapping(value = "/sources", params = { "credentials", "!objects" })
	Object renew(@RequestParam String credentials, @RequestBody Request input, HttpServletRequest request) {
		var actor = access.actor(request, "source:manage");
		SourceController.manage(actor);
		actor.require("source:read");
		actor.require("source:test");
		actor.require("source:inspect");
		if ("check".equals(credentials)) {
			var entries = prepare(actor.tenant(), input);
			var verified = probe(actor.tenant(), entries);
			access.confirm(request, actor);
			var ticket = new Ticket(actor.tenant(), actor.uid(), actor.version(), Instant.now().plusSeconds(LIFETIME), entries);
			return Map.of("ticket", retain(ticket), "seconds", LIFETIME, "verified", verified);
		}
		check(List.of("apply", "cancel").contains(credentials) && input.ticket() != null && input.password() == null && input.items() == null, "请选择有效的验证结果");
		var ticket = take(input.ticket(), actor);
		if ("cancel".equals(credentials)) {
			return Map.of("cancelled", true);
		}
		// 验证完成后，源库的凭据、权限或对象仍可能发生变化。
		probe(actor.tenant(), ticket.entries());
		synchronized (sources) {
			access.confirm(request, actor);
			sources.tx.executeWithoutResult(status -> write(ticket));
		}
		return Map.of("updated", ticket.entries().size());
	}

	List<Entry> prepare(long tenant, Request input) {
		check(input.ticket() == null && input.password() != null && !input.password().isEmpty(), "请输入数据库的新密码");
		check(input.items() != null && !input.items().isEmpty() && input.items().size() <= 12, "请选择 1 至 12 个直连");
		var seen = new HashSet<String>();
		var entries = new ArrayList<Entry>();
		for (var item : input.items()) {
			check(item != null && item.id() != null && !item.id().isBlank() && seen.add(item.id()), "请勿重复选择连接");
			var source = store.need(tenant, "source", item.id(), Source.class);
			conflict(!source.paused() && source.revision() == item.revision(), CHANGED);
			check((DirectConnections.PREFIX + source.id()).equals(source.ref()), "仅支持更新已保存的数据库直连");
			var current = store.need(tenant, DirectConnections.KIND, source.ref(), Saved.class);
			conflict(source.ref().equals(current.ref()) && source.object().equals(current.object()), CHANGED);
			check(entries.isEmpty() || entries.get(0).next().endpoint().equals(current.endpoint()), "只能选择同一数据库、模式和账号下的直连");
			var next = conn.direct.prepare(tenant, source.id(), new Draft(current.endpoint(), input.password()), source.object());
			entries.add(new Entry(source, Store.hash(current.sealed()), next));
		}
		return List.copyOf(entries);
	}

	private List<Result> probe(long tenant, List<Entry> entries) {
		var results = new ArrayList<Result>();
		for (var entry : entries) {
			var source = entry.source();
			try {
				var spec = conn.direct.resolve(tenant, entry.next());
				var columns = conn.readObject(spec, source.object(), false).columns();
				results.add(new Result(source.id(), columns.size()));
			} catch (ResponseStatusException ex) {
				throw new ResponseStatusException(ex.getStatusCode(), source.name() + " 验证失败，" + ex.getReason() + "。未更新任何连接");
			}
		}
		return results;
	}

	// 按来源编号排序加锁，防止不同选中顺序形成交叉等待。只替换密文，保留数据版本和所有复核状态。
	void write(Ticket ticket) {
		var tenant = ticket.tenant();
		var ordered = ticket.entries().stream().sorted(Comparator.comparing(e -> e.source().id())).toList();
		for (var entry : ordered) {
			var s = sources.lockedSource(tenant, entry.source().id());
			var old = store.need(tenant, DirectConnections.KIND, s.ref(), Saved.class);
			conflict(s.equals(entry.source()) && old.endpoint().equals(entry.next().endpoint()) && old.ref().equals(s.ref()) && old.object().equals(s.object())
				&& entry.previous().equals(Store.hash(old.sealed())), CHANGED);
		}
		conflict(ticket.expires().isAfter(Instant.now()), EXPIRED);
		for (var entry : ordered) {
			store.put(tenant, DirectConnections.KIND, entry.next().ref(), ticket.uid(), entry.next());
			store.remove(tenant, SourceDiagnosis.KIND, entry.source().id());
			store.run(tenant, entry.source().id(), "CREDENTIALS", "直连凭据已更新 · 操作人 " + ticket.uid() + " · 本次 " + ordered.size() + " 个连接");
		}
	}

	// 实例内短时保存新密文，同一操作人重新验证后先前的确认失效。
	@Scheduled(fixedDelay = 60000)
	synchronized void expire() {
		var now = Instant.now();
		pending.values().removeIf(v -> !v.expires().isAfter(now));
	}

	synchronized String retain(Ticket ticket) {
		expire();
		pending.values().removeIf(v -> v.tenant() == ticket.tenant() && v.uid() == ticket.uid());
		conflict(pending.size() < 128, "待确认的请求较多，请稍后重试");
		var key = Store.id();
		pending.put(key, ticket);
		return key;
	}

	synchronized Ticket take(String key, Actor actor) {
		var ticket = pending.get(key);
		conflict(ticket != null && ticket.tenant() == actor.tenant() && ticket.uid() == actor.uid() && ticket.version().equals(actor.version())
			&& ticket.expires().isAfter(Instant.now()), EXPIRED);
		pending.remove(key);
		return ticket;
	}

	record Item(String id, int revision) {
	}

	record Request(List<Item> items,String password,String ticket){
        @Override
        public String toString() {
            return "直连凭据更新";
        }
    }

	record Entry(Source source, String previous, Saved next) {
	}

	record Result(String id, int columns) {
	}

	record Ticket(long tenant, long uid, String version, Instant expires, List<Entry> entries) {
	}
}
