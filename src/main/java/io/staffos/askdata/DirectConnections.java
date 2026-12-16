
package io.staffos.askdata;

import static io.staffos.askdata.Store.check;
import static io.staffos.askdata.Store.conflict;
import io.staffos.askdata.Connections.Spec;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class DirectConnections {
	static final String PREFIX = "direct:";
	static final String KIND = "endpoint";
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String HOST = "[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}";
	final Path policy;
	final Store store;

	DirectConnections(Store store, @Value("${ask.connections}") String config) {
		this.store = store;
		policy = Path.of(config).resolveSibling("direct.json");
	}

	Policy rules() {
		try {
			var value = store.json.readValue(Files.readString(policy), Policy.class);
			if (value.targets() != null && Base64.getDecoder().decode(value.key()).length == 32) {
				return value;
			}
		} catch (Exception ignored) {
			// 不返回配置路径、密钥或解析错误。
		}
		throw unavailable();
	}

	static ResponseStatusException unavailable() {
		return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "直连配置不可用，请管理员检查网络策略和凭据密钥");
	}

	// 仅在匹配授权目标后交给 JDBC 使用数字地址，避免再次解析主机名。
	static String address(long tenant, Endpoint endpoint, List<Target> targets) {
		endpoint.validate();
		try {
			var requested = InetAddress.getByName(endpoint.host());
			check(requested instanceof Inet4Address && !requested.isAnyLocalAddress() && !requested.isLoopbackAddress() && !requested.isLinkLocalAddress()
				&& !requested.isMulticastAddress(), "不支持该数据库地址");
			for (var rule : targets) {
				if (tenant != rule.tenant() || !endpoint.engine().equals(rule.engine()) || endpoint.port() != rule.port()) {
					continue;
				}
				if (rule.host().contains("/")) {
					if (inRange(requested, rule.host())) {
						return requested.getHostAddress();
					}
				} else {
					try {
						if (Arrays.asList(InetAddress.getAllByName(rule.host())).contains(requested)) {
							return requested.getHostAddress();
						}
					} catch (UnknownHostException ignored) {
						// 一个目标离线不应妨碍同租户的其他目标。
					}
				}
			}
		} catch (UnknownHostException ignored) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "数据库主机名无法解析，请核对地址");
		}
		throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "该地址或端口不在当前租户的数据库网络授权范围内");
	}

	private static boolean inRange(InetAddress addr, String cidr) {
		if (!cidr.matches("[0-9.]+/([1-9]|[12][0-9]|3[0-2])")) {
			return false;
		}
		try {
			String[] parts = cidr.split("/");
			byte[] base = InetAddress.getByName(parts[0]).getAddress();
			byte[] dest = addr.getAddress();
			int bits = Integer.parseInt(parts[1]);
			for (int i = 0; i < bits; i++) {
				if (((base[i / 8] ^ dest[i / 8]) & (128 >> (i % 8))) != 0) {
					return false;
				}
			}
			return true;
		} catch (UnknownHostException ignored) {
			return false;
		}
	}

	Saved prepare(long tenant, String source, Draft draft, String object) {
		var e = draft.endpoint();
		check(e != null, "请填写数据库配置");
		e.validate();
		String ref = PREFIX + source;
		if (draft.password() == null || draft.password().isEmpty()) {
			Saved old = store.get(tenant, KIND, ref, Saved.class);
			check(old != null && old.endpoint().equals(e), "首次连接或变更数据库参数后，请重新输入密码");
			return new Saved(ref, e, object, old.sealed());
		}
		check(draft.password().getBytes(StandardCharsets.UTF_8).length <= 1024, "密码过长");
		return new Saved(ref, e, object, crypt(tenant, ref, e, draft.password(), true));
	}

	Spec resolve(long tenant, Saved value) {
		var e = value.endpoint();
		String host = address(tenant, e, rules().targets());
		String password = crypt(tenant, value.ref(), e, value.sealed(), false);
		return new Spec(tenant, e.engine(), host, e.port(), e.database(), e.schema(), e.user(), password,
			value.object() == null ? List.of() : List.of(value.object()));
	}

	private String crypt(long tenant, String ref, Endpoint endpoint, String input, boolean encrypt) {
		try {
			byte[] data = encrypt ? input.getBytes(StandardCharsets.UTF_8) : Base64.getDecoder().decode(input);
			byte[] nonce = new byte[12];
			if (encrypt) {
				RANDOM.nextBytes(nonce);
			} else {
				conflict(data.length >= 28, "连接凭据不可用");
				System.arraycopy(data, 0, nonce, 0, 12);
			}
			var cipher = Cipher.getInstance("AES/GCM/NoPadding");
			var key = new SecretKeySpec(Base64.getDecoder().decode(rules().key()), "AES");
			cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
			cipher.updateAAD(store.json.writeValueAsBytes(List.of(tenant, ref, endpoint)));
			if (!encrypt) {
				return new String(cipher.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8);
			}
			byte[] result = Arrays.copyOf(nonce, 12 + cipher.getOutputSize(data.length));
			cipher.doFinal(data, 0, data.length, result, 12);
			return Base64.getEncoder().encodeToString(result);
		} catch (GeneralSecurityException | IllegalArgumentException ignored) {
			throw unavailable();
		}
	}

	record Endpoint(String engine, String host, int port, String database, String schema, String user) {
        void validate() {
            check("postgres".equals(engine) || "mysql".equals(engine), "请选择数据库类型");
            check(host != null && host.matches(HOST) && !host.contains("..") && port > 0 && port <= 65535, "请填写有效的主机名或 IP 和 1 至 65535 的端口");
            check(database != null && database.matches("[a-zA-Z0-9_][a-zA-Z0-9_-]{0,62}"), "请核对数据库名称");
            check(schema != null && ("mysql".equals(engine) ? database.equals(schema) : schema.matches("[a-zA-Z_][a-zA-Z0-9_]{0,62}")), "请核对数据库模式");
            check(user != null && !user.isBlank() && user.length() <= 128 && user.chars().noneMatch(Character::isISOControl), "请填写数据库用户名");
        }
    }

	record Draft(Endpoint endpoint, String password) {
        @Override
        public String toString() {
            return "数据库直连";
        }
    }

	record Saved(String ref, Endpoint endpoint, String object, String sealed) {
        Object choice() {
            return Map.of("ref", ref, "engine", endpoint.engine(), "schema", endpoint.schema(), "objects", List.of(object), "endpoint", endpoint);
        }
    }

	record Target(long tenant, String engine, String host, int port) {
	}

	record Policy(String key, List<Target> targets) {
        @Override
        public String toString() {
            return "数据库网络策略";
        }
    }
}
