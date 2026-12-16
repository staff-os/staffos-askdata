
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** 审计列表、分类统计和工作簿使用同一租户条件。序号上界阻止翻页时混入后续访问。 */
final class AuditSearch {
	private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
	private static final int MAX_EXPORT = 5000;
	private final Store store;
	private final long tenant;
	private final Map<String, String> params;
	private final List<Object> values = new ArrayList<>();
	private final StringBuilder where = new StringBuilder(" FROM audit WHERE tenant=?");
	private final Map<String, Object> response = new HashMap<>();

	AuditSearch(Store store, long tenant, Map<String, String> params) {
		this.store = store;
		this.tenant = tenant;
		this.params = params;
		values.add(tenant);
	}

	private String field(String key) {
		return params.getOrDefault(key, "").strip();
	}

	private long number(String key, long fallback) {
		var raw = field(key);
		if (raw.isEmpty()) {
			return fallback;
		}
		check(raw.matches("[0-9]{1,19}"), "账号、事件编号及分页参数须为非负整数");
		try {
			return Long.parseLong(raw);
		} catch (NumberFormatException ex) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "编号超出范围");
		}
	}

	private LocalDate date(String key) {
		var raw = field(key);
		if (raw.isEmpty()) {
			return null;
		}
		check(raw.matches("[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}"), "请使用年-月-日格式");
		try {
			return LocalDate.parse(raw);
		} catch (DateTimeParseException ex) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "审计日期无效");
		}
	}

	private void match(String predicate, Object value) {
		where.append(" AND ").append(predicate);
		values.add(value);
	}

	private void filters() {
		if (!field("actor").isEmpty()) {
			match("actor=?", number("actor", 0));
		}
		String action = field("action");
		check(action.length() <= 100, "接口过长");
		if (!action.isEmpty()) {
			match("action=?", action);
		}
		var start = date("start");
		var end = date("end");
		check(start == null || end == null || !start.isAfter(end), "开始日期不能晚于结束日期");
		if (start != null) {
			match("happened>=?", Timestamp.from(start.atStartOfDay(ZONE).toInstant()));
		}
		if (end != null) {
			match("happened<?", Timestamp.from(end.plusDays(1).atStartOfDay(ZONE).toInstant()));
		}
		String q = field("q");
		check(q.length() <= 100, "请缩短搜索条件");
		if (!q.isEmpty()) {
			String term = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
			where.append(" AND (CAST(actor AS VARCHAR) LIKE ? ESCAPE '!' OR action LIKE ? ESCAPE '!'")
				.append(" OR CAST(outcome AS VARCHAR) LIKE ? ESCAPE '!' OR policy LIKE ? ESCAPE '!')");
			values.addAll(List.of(term, term, term, term));
		}
	}

	// 锚点账号、时间均以本租户的服务端记录为准。普通条件不带入上下文。
	private void context(long focus, long ceiling) {
		var anchors = store.db.query("SELECT actor,happened,policy FROM audit WHERE tenant=? AND seq=? AND seq<=?",
			(rs, i) -> new Anchor(rs.getLong(1), rs.getTimestamp(2), rs.getString(3)), tenant, focus, ceiling);
		conflict(!anchors.isEmpty(), "事件不可用，请重新查询审计");
		var a = anchors.get(0);
		var time = a.time().toInstant();
		match("actor=?", a.actor());
		match("happened>=?", Timestamp.from(time.minusSeconds(300)));
		match("happened<=?", Timestamp.from(time.plusSeconds(300)));
		response.put("focus", Map.of("seq", Long.toString(focus), "actor", Long.toString(a.actor()), "happened", time, "policy", a.policy()));
	}

	private void counts() {
		var totals = new HashMap<>(Map.of("all", 0L, "success", 0L, "denied", 0L, "failed", 0L));
		store.db.query("SELECT outcome,COUNT(*)" + where + " GROUP BY outcome", rs -> {
			int status = rs.getInt(1);
			long count = rs.getLong(2);
			String key = status >= 200 && status < 300 ? "success" : status == 401 || status == 403 ? "denied" : "failed";
			totals.merge(key, count, Long::sum);
			totals.merge("all", count, Long::sum);
		}, values.toArray());
		response.put("counts", totals);
	}

	private void outcome() {
		String mode = params.getOrDefault("outcome", "all");
		check(List.of("all", "success", "denied", "failed").contains(mode), "无效的结果筛选");
		where.append(switch (mode) {
			case "success" -> " AND outcome BETWEEN 200 AND 299";
			case "denied" -> " AND outcome IN (401,403)";
			case "failed" -> " AND outcome NOT BETWEEN 200 AND 299 AND outcome NOT IN (401,403)";
			default -> "";
		});
	}

	Object read(boolean export) {
		boolean page = Boolean.parseBoolean(field("page"));
		boolean summary = Boolean.parseBoolean(field("summary"));
		long before = number("before", 0);
		long limit = number("limit", 100);
		check(limit >= 1 && limit <= 100, "每页应为 1 至 100 条");
		check(!export || page && before == 0, "导出请使用当前完整筛选");
		if (export) {
			limit = MAX_EXPORT;
		}
		long focus = number("focus", 0);
		if (summary || focus > 0 || export || !field("ceiling").isEmpty()) {
			long latest = store.db.queryForObject("SELECT COALESCE(MAX(seq),0) FROM audit WHERE tenant=?", Long.class, tenant);
			long ceiling = Math.min(latest, number("ceiling", latest));
			match("seq<=?", ceiling);
			response.put("ceiling", Long.toString(ceiling));
			if (focus > 0) {
				context(focus, ceiling);
			}
		}
		if (focus == 0) {
			filters();
		}
		if (summary && !export) {
			counts();
		}
		outcome();
		if (before > 0) {
			match("seq<?", before);
		}
		var rows = store.db.queryForList("SELECT seq,actor,action,outcome,policy,happened" + where + " ORDER BY seq DESC LIMIT ?", args(limit + 1));
		check(!export || rows.size() <= limit, "导出最多 5000 条，请缩小筛选范围");
		var items = rows.stream().limit(limit).toList();
		if (!page) {
			return items;
		}
		for (var row : items) {
			row.put("actor", row.get("actor").toString());
			row.put("seq", row.get("seq").toString());
		}
		response.put("items", items);
		response.put("more", rows.size() > limit);
		return response;
	}

	private Object[] args(long limit) {
		values.add(limit);
		return values.toArray();
	}

	private record Anchor(long actor, Timestamp time, String policy) {
	}
}
