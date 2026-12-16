
package io.staffos.askdata;

import static io.staffos.askdata.Store.hash;
import static io.staffos.askdata.Store.permit;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class Access {
	static final List<String> REGIONS = List.of("华东", "华北", "华南", "华中", "西北", "西南", "东北");
	static final List<String> METRICS = List.of("net", "paid", "refund");

	final Store store;
	final RemoteJson remote;
	final String origin;
	final String gateway;
	final String steward;

	Access(Store store, RemoteJson remote, @Value("${ask.origin}") String origin, @Value("${ask.gateway}") String gateway,
		@Value("${ask.steward:}") String steward) {
		this.store = store;
		this.remote = remote;
		this.origin = origin;
		this.gateway = gateway;
		this.steward = steward;
	}

	Actor identify(HttpServletRequest r) {
		if ("POST".equals(r.getMethod())) {
			permit(origin.equals(r.getHeader("Origin")) && "1".equals(r.getHeader("X-Askdata")));
		}
		var cookies = Arrays.stream(r.getCookies() == null ? new Cookie[0] : r.getCookies()).filter(c -> "STAFFOS_SID".equals(c.getName())).toList();
		if (cookies.size() != 1) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请通过 StaffOS 登录");
		}
		String sid = cookies.get(0).getValue();
		permit(sid.matches("[a-zA-Z0-9_-]{1,128}") && sid.equals(r.getHeader("X-Platform-Session-Id")));
		var payload = remote.send(
			HttpRequest.newBuilder(URI.create(gateway + "/auth/me")).timeout(Duration.ofSeconds(4)).header("Cookie", "STAFFOS_SID=" + sid).GET().build(), true);
		var data = payload.path("data");
		var u = data.path("user");
		permit(payload.path("code").asInt(-1) == 200 && !u.path("pwdMustChange").asBoolean(true) && !u.path("locked").asBoolean(false)
			&& u.path("enabled").asBoolean(true));
		if (u.hasNonNull("accountExpireAt")) {
			permit(Instant.parse(u.path("accountExpireAt").asString()).isAfter(Instant.now()));
		}
		long t = u.path("tenantId").asLong(-1);
		long uid = u.path("userId").asLong(-1);
		long org = u.path("primaryOrgId").asLong(-1);
		permit(
			t >= 0 && uid >= 0 && Long.toString(t).equals(r.getHeader("X-Platform-Tenant-Id")) && Long.toString(uid).equals(r.getHeader("X-Platform-User-Id")));
		r.setAttribute("tenant", t);
		r.setAttribute("uid", uid);
		r.setAttribute("sourceOperator", new DatasetReaders.Member(Long.toString(uid), u.path("username").asString(""), u.path("realName").asString(""),
			u.path("primaryOrgName").asString("")));
		boolean visible = false;
		for (var v : data.path("products")) {
			if ("askdata".equals(v.path("productKey").asString(""))) {
				visible = true;
			}
		}
		Set<String> codes = new TreeSet<>();
		boolean directory = false;
		boolean organizations = false;
		for (var p : data.path("permissions")) {
			organizations |= "iam:org:list".equals(p.asString(""));
			directory |= "iam:user:list".equals(p.asString(""));
			if (p.asString("").startsWith("askdata:")) {
				codes.add(p.asString());
			}
		}
		r.setAttribute("staffDirectory", directory);
		r.setAttribute("staffOrganizations", organizations);
		permit(visible && codes.containsAll(Set.of("askdata:entry", "askdata:catalog:read")));
		Policy user = store.get(t, "policy", "user-" + uid, Policy.class);
		Policy team = store.get(t, "policy", "org-" + org, Policy.class);
		Policy result = resolve(user, team, steward.equals(t + ":" + uid));
		String version = hash(store.json.writeValueAsString(List.of(result, codes, org, revision(t, "user-" + uid), revision(t, "org-" + org))));
		r.setAttribute("policy", version);
		return new Actor(t, uid, org, codes, result, version);
	}

	String revision(long t, String subject) {
		var head = store.get(t, "policyHead", subject, Policies.Head.class);
		return head == null ? "" : head.revision();
	}

	static Policy resolve(Policy user, Policy team, boolean steward) {
		if (user == null && team == null && steward) {
			return new Policy("bootstrap", true, REGIONS, METRICS, true, 0);
		}
		permit(user != null || team != null);
		var p = user == null ? team : user;
		permit(valid(p) && (team == null || valid(team)));
		if (user == null || team == null) {
			return p;
		}
		var regions = p.regions().stream().filter(team.regions()::contains).toList();
		var metrics = p.metrics().stream().filter(team.metrics()::contains).toList();
		permit(!regions.isEmpty() && !metrics.isEmpty());
		return new Policy(p.subject(), true, regions, metrics, p.channel() && team.channel(), Math.max(p.minGroup(), team.minGroup()),
			intersect(p.domains(), team.domains()), earlier(p.expiresAt(), team.expiresAt()));
	}

	static boolean valid(Policy p) {
		return p.enabled() && (p.expiresAt() == null || p.expiresAt().isAfter(Instant.now()));
	}

	static Instant earlier(Instant a, Instant b) {
		return a == null ? b : b == null || a.isBefore(b) ? a : b;
	}

	static boolean includes(List<String> allowed, String domain) {
		return allowed == null || allowed.stream().anyMatch(parent -> domain.equals(parent) || domain.startsWith(parent + "/"));
	}

	static List<String> intersect(List<String> a, List<String> b) {
		if (a == null || b == null) {
			return a == null ? b : a;
		}
		return java.util.stream.Stream.concat(a.stream(), b.stream()).filter(d -> includes(a, d) && includes(b, d)).distinct().sorted().toList();
	}

	Actor actor(HttpServletRequest r, String code) {
		Actor a = identify(r);
		a.require(code);
		return a;
	}

	void confirm(HttpServletRequest r, Actor a) {
		var directory = r.getAttribute("staffDirectory");
		var organizations = r.getAttribute("staffOrganizations");
		permit(a.equals(identify(r)) && java.util.Objects.equals(directory, r.getAttribute("staffDirectory"))
			&& java.util.Objects.equals(organizations, r.getAttribute("staffOrganizations")));
	}

	record Policy(String subject, boolean enabled, List<String> regions, List<String> metrics, boolean channel, int minGroup,
		List<String> domains, Instant expiresAt) {
		Policy(String subject, boolean enabled, List<String> regions, List<String> metrics, boolean channel, int minGroup) {
			this(subject, enabled, regions, metrics, channel, minGroup, null, null);
		}
	}

	record Actor(long tenant, long uid, long org, Set<String> permissions, Policy policy, String version) {
		void require(String code) {
			permit(has(code));
		}

		boolean has(String code) {
			return permissions.contains("askdata:" + code);
		}
	}
}
