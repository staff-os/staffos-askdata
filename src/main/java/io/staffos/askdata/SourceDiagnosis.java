
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.DirectConnections.Saved;
import io.staffos.askdata.SourceController.Source;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class SourceDiagnosis {
	static final String KIND = "sourceCheck";
	private final SourceController sources;
	private final Store store;

	SourceDiagnosis(SourceController sources) {
		this.sources = sources;
		store = sources.store;
	}

	@PostMapping(value = "/sources/test", params = "diagnose=true")
	Result diagnose(@RequestBody Request request, HttpServletRequest r) {
		var actor = sources.access.actor(r, "source:test");
		actor.require("source:read");
		SourceController.manage(actor);
		check(request.id() != null && !request.id().isBlank(), "请选择连接");
		long tenant = actor.tenant();
		var before = store.get(tenant, KIND, request.id(), Result.class);
		var source = store.need(tenant, "source", request.id(), Source.class);
		conflict(!source.paused() && source.revision() == request.revision(), "连接已暂停或变更，请刷新目录");
		check(!"csv".equals(source.ref()), "本地文件不支持数据库诊断");
		var saved = endpoint(tenant, source);
		var result = probe(tenant, source, saved);
		sources.access.confirm(r, actor);
		sources.tx.executeWithoutResult(status -> commit(tenant, actor.uid(), source, saved, before, result));
		return result;
	}

	private Saved endpoint(long tenant, Source source) {
		if (!source.ref().startsWith(DirectConnections.PREFIX)) {
			return null;
		}
		var saved = store.need(tenant, DirectConnections.KIND, source.ref(), Saved.class);
		conflict((DirectConnections.PREFIX + source.id()).equals(source.ref()) && source.ref().equals(saved.ref()) && source.object().equals(saved.object()),
			"连接配置已变化，请刷新目录");
		return saved;
	}

	// 探查期间不持有数据库锁。只允许使用已保存对象，不接受客户端输入地址、账号或查询。
	private Result probe(long tenant, Source source, Saved saved) {
		long start = System.nanoTime();
		String code = "OK";
		int columns = 0;
		try {
			var spec = saved == null ? sources.conn.specs(tenant).get(source.ref()) : sources.conn.direct.resolve(tenant, saved);
			if (spec == null || !spec.objects().contains(source.object())) {
				code = "REFERENCE";
			} else {
				columns = sources.conn.readObject(spec, source.object(), false).columns().size();
			}
		} catch (DatabaseIssue ex) {
			code = ex.code;
		} catch (ResponseStatusException ex) {
			// 不把授权、并发错误改写为普通诊断结果。
			int status = ex.getStatusCode().value();
			if (status != 422 && status != 503) {
				throw ex;
			}
			code = "CONFIG";
		}
		return new Result(source.id(), source.revision(), code, columns, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), Instant.now());
	}

	void commit(long tenant, long uid, Source source, Saved saved, Result before, Result result) {
		var locked = sources.lockedSource(tenant, source.id());
		conflict(source.equals(locked) && Objects.equals(saved, endpoint(tenant, locked))
			&& Objects.equals(before, store.get(tenant, KIND, source.id(), Result.class)), "连接或诊断结果已变化，请刷新目录");
		store.put(tenant, KIND, source.id(), uid, result);
	}

	// 对外只使用固定类别和提示，不传递 JDBC 异常中的登录名、地址或 SQL。
	static DatabaseIssue failure(SQLException ex) {
		String state = Objects.toString(ex.getSQLState(), "");
		if (state.startsWith("28") || ex.getErrorCode() == 1045) {
			return new DatabaseIssue("AUTH", "只读账号认证失败");
		}
		if (state.startsWith("08")) {
			return new DatabaseIssue("NETWORK", "无法连接数据库");
		}
		if (state.startsWith("42")) {
			return new DatabaseIssue("OBJECT", "对象不可见或无权读取");
		}
		if (state.startsWith("3D")) {
			return new DatabaseIssue("CONFIG", "数据库不可用，请核对配置");
		}
		return new DatabaseIssue("QUERY", "只读查询失败或超时");
	}

	static final class DatabaseIssue extends ResponseStatusException {
		final String code;

		DatabaseIssue(String code, String reason) {
			super(HttpStatus.BAD_GATEWAY, reason);
			this.code = code;
		}
	}

	record Request(String id, int revision) {
	}

	record Result(String source, int revision, String code, int columns, long elapsedMs, Instant checkedAt) {
	}
}
