
package io.staffos.askdata;

import static io.staffos.askdata.Store.permit;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

// 会话由 Access 核验。仅允许读取当前租户人员或组织，目录之间不互相授予权限。
final class StaffDirectory {
	private final Access access;
	private final HttpServletRequest request;
	private final long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();

	StaffDirectory(Access access, HttpServletRequest request) {
		this.access = access;
		this.request = request;
	}

	boolean allowed(boolean user) {
		return Boolean.TRUE.equals(request.getAttribute(user ? "staffDirectory" : "staffOrganizations"));
	}

	JsonNode users(String keyword, int page) {
		return get(true, "?status=1&size=10&page=" + page + "&keyword=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8));
	}

	JsonNode user(String id) {
		permit(id.matches("0|[1-9][0-9]{0,18}"));
		return get(true, "/" + id);
	}

	JsonNode organizations(String keyword) {
		return get(false, "?keyword=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8));
	}

	static boolean active(JsonNode row) {
		return !(row.path("status").asInt(-1) != 1 || row.path("locked").asBoolean(true) || row.path("pwdMustChange").asBoolean(true)
			|| row.path("expired").asBoolean(false)
			|| row.hasNonNull("accountExpireAt") && !Instant.parse(row.path("accountExpireAt").asString()).isAfter(Instant.now()));
	}

	private JsonNode get(boolean user, String suffix) {
		permit(allowed(user));
		long remaining = deadline - System.nanoTime();
		if (remaining <= 0) {
			throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "目录核验超时，请重试");
		}
		var http = HttpRequest.newBuilder(URI.create(access.gateway + (user ? "/api/iam/users" : "/api/iam/orgs/tree") + suffix))
			.timeout(Duration.ofNanos(Math.min(remaining, Duration.ofSeconds(4).toNanos())))
			.header("Cookie", "STAFFOS_SID=" + request.getHeader("X-Platform-Session-Id")).GET().build();
		boolean detail = suffix.startsWith("/");
		var result = access.remote.send(http, true, detail);
		if (detail && (result.isEmpty() || result.path("code").asInt(-1) == 404)) {
			return result.path("missing");
		}
		if (result.path("code").asInt(-1) != 200 || !(user ? result.path("data").isObject() : result.path("data").isArray())) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "StaffOS 目录暂不可用");
		}
		return result.path("data");
	}
}
