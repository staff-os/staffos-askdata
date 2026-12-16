
package io.staffos.askdata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import com.sun.net.httpserver.HttpServer;
import io.staffos.askdata.Access.Policy;
import io.staffos.askdata.Connections.Amount;
import io.staffos.askdata.Connections.Control;
import io.staffos.askdata.Connections.Input;
import jakarta.servlet.http.Cookie;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@SpringBootTest(properties = { "spring.datasource.url=jdbc:h2:mem:qa;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE", "spring.datasource.username=sa",
	"ask.connections=target/empty.json", "ask.origin=http://test", "ask.steward=0:2001" })
class AskdataTest {
	static HttpServer gateway;
	static int currentOrg;
	static boolean listUsers;
	static boolean noFeedback;
	static boolean noApproval;
	static boolean noBoardReview;
	static long uid = 2001;
	static boolean change;
	static int calls;
	static final Control CONTROL = new Control(LocalDate.of(2026, 12, 14), new Amount(4, 105000000, 5000000), new Amount(4, 90000000, 10000000));
	@Autowired
	WebApplicationContext web;
	@Autowired
	Store db;
	MockMvc mvc;
	String csv;

	@DynamicPropertySource
	static void setup(DynamicPropertyRegistry props) throws Exception {
		gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var permissions = java.util.regex.Pattern.compile("code: \"(askdata:[^\"]+)\"").matcher(Files.readString(Path.of("manifest.yaml"))).results()
			.map(x -> "\"" + x.group(1) + "\"").toList();
		gateway.createContext("/auth/me", e -> {
			String body = "{\"code\":200,\"data\":{\"user\":{\"tenantId\":0,\"userId\":" + uid + ",\"primaryOrgId\":13,\"pwdMustChange\":false,\"locked\":"
				+ (change && calls++ > 0) + "},\"products\":[{\"productKey\":\"askdata\"}],\"permissions\":[\"askdata:entry\","
				+ (listUsers ? "\"iam:user:list\",\"iam:org:list\"," : "")
				+ String
					.join(",",
						permissions.stream().filter(p -> !noFeedback || !p.contains("query:feedback"))
							.filter(p -> !noApproval || !p.contains("definition:approve")).filter(p -> !noBoardReview || !p.contains("board:review")).toList())
				+ "]}}";
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			e.sendResponseHeaders(200, bytes.length);
			e.getResponseBody().write(bytes);
			e.close();
		});
		gateway.createContext("/api/iam/orgs/tree", e -> {
			var child = Map.of("id", 51, "orgName", "仓储组", "orgCode", "warehouse", "status", 1);
			var root = Map.of("id", 50, "orgName", "总部", "status", 1, "children", List.of(child));
			byte[] bytes = new tools.jackson.databind.ObjectMapper().writeValueAsBytes(Map.of("code", 200, "data", List.of(root)));
			e.sendResponseHeaders(200, bytes.length);
			e.getResponseBody().write(bytes);
			e.close();
		});
		gateway.createContext("/api/iam/users", e -> {
			String path = e.getRequestURI().getPath();
			var mapper = new tools.jackson.databind.ObjectMapper();
			if (!"STAFFOS_SID=sid".equals(e.getRequestHeaders().getFirst("Cookie")) || path.endsWith("/30")) {
				e.sendResponseHeaders(404, -1);
				e.close();
				return;
			}
			var rows = new java.util.ArrayList<Object>();
			int last = path.endsWith("/28") ? 28 : 27;
			for (int id = 20; id <= last; id++) {
				rows.add(Map.of("id", id, "username", "account" + id, "realName", "同名", "status", id == 21 ? 0 : 1, "locked", id == 22, "pwdMustChange",
					id == 23, "expired", id == 24, "primaryOrgId", id == 25 ? 50 : currentOrg, "phone", "未授权联系方式"));
			}
			// 26 的详情故意返回不匹配的身份，覆盖目录搜索后人员身份变化的场景。
			int index = path.matches(".*/2[0-57-8]") ? Integer.parseInt(path.substring(path.length() - 1)) : 0;
			var bytes = mapper.writeValueAsBytes(Map.of("code", 200, "data", path.endsWith("/users") ? Map.of("items", rows, "total", 12) : rows.get(index)));
			e.sendResponseHeaders(200, bytes.length);
			e.getResponseBody().write(bytes);
			e.close();
		});
		gateway.createContext("/chat", e -> {
			var prompt = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			var content = prompt.contains("这些仓分别放了多少货") ? "[\"库存量\",\"仓库\",\"\"]"
				: prompt.contains("单行进账") ? "[[\"paid\",\"total\",null,null]]"
					: prompt.contains("两行进账") ? "[[\"net\",\"total\",null,null],[\"refund\",\"total\",null,null]]"
						: prompt.contains("数组进账") ? "[\"paid\",\"total\",null,\"null\"]"
							: prompt.contains("错误输出") ? "broken"
								: prompt.contains("冲突测试") ? "{\"metric\":\"net\",\"group\":\"total\",\"region\":null,\"channel\":null}"
									: "{\"metric\":\"paid\",\"group\":\"total\",\"region\":null,\"channel\":null}";
			var bytes = new tools.jackson.databind.ObjectMapper().writeValueAsBytes(Map.of("choices", List.of(Map.of("message", Map.of("content", content)))));
			e.sendResponseHeaders(200, bytes.length);
			e.getResponseBody().write(bytes);
			e.close();
		});
		gateway.createContext("/slow", e -> {
			try {
				Thread.sleep(300);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			} finally {
				e.close();
			}
		});
		gateway.start();
		props.add("ask.model.url", () -> "http://127.0.0.1:" + gateway.getAddress().getPort() + "/chat");
		props.add("ask.model", () -> "test");
		props.add("ask.gateway", () -> "http://127.0.0.1:" + gateway.getAddress().getPort());
	}

	@AfterAll
	static void stop() {
		gateway.stop(0);
	}

	@BeforeEach
	void reset() throws Exception {
		uid = 2001;
		currentOrg = 51;
		noFeedback = false;
		noApproval = false;
		noBoardReview = false;
		listUsers = false;
		change = false;
		calls = 0;
		mvc = MockMvcBuilders.webAppContextSetup(web).build();
		Files.writeString(Path.of("target/empty.json"), "{}");
		db.db.update("DELETE FROM asset");
		csv = Files.readString(Path.of("docs/source-example/events.csv")).replaceAll("(?m)^1,", "0,");
	}

	JsonNode api(String path, Object value, int status) throws Exception {
		var req = value == null ? get(path) : post(path).contentType("application/json").content(db.json.writeValueAsString(value));
		var result = mvc.perform(req.header("Origin", "http://test").header("X-Askdata", "1").header("X-Platform-Session-Id", "sid")
			.header("X-Platform-Tenant-Id", "0").header("X-Platform-User-Id", uid).cookie(new Cookie("STAFFOS_SID", "sid"))).andReturn().getResponse();
		assertEquals(status, result.getStatus(), () -> path + " " + new String(result.getContentAsByteArray(), StandardCharsets.UTF_8));
		return db.json.readTree(result.getContentAsByteArray());
	}

	JsonNode api(String path, Object value) throws Exception {
		return api(path, value, 200);
	}

	String source() throws Exception {
		return api("/sources", new SourceController.Change("save", null, "账本", "csv", null, false, 0)).path("id").asString();
	}

	String publish(String src, String batch) throws Exception {
		var candidate = api("/datasets/validate", new SourceController.Validate(src, csv, batch, Map.of(), CONTROL));
		var id = candidate.path("id").asString();
		api("/datasets/publish", Map.of("id", id, "rollback", false));
		return id;
	}

	private static final String PROPERTIES = "/sources?properties=save";

	private Map<String, Object> properties(String key) {
		var body = new java.util.HashMap<String, Object>();
		body.put("id", key);
		body.put("revision", 1);
		body.put("original", "账本");
		body.put("name", "门店日结");
		body.put("description", "  每日九点更新\n退货次日入账  ");
		body.put("mode", "self");
		return body;
	}

	@Test
	void propertiesRetainPendingAndMapping() throws Exception {
		var key = source();
		var draft = new SourceController.MappingInput(null, csv, Map.of("tenant", csv.split(",")[0]));
		var mapping = api("/sources", new SourceController.Change("mapping", key, null, null, null, false, 0, 1, null, draft));
		var candidate = api("/datasets/validate", new SourceController.Validate(key, csv, "property-batch", Map.of(), CONTROL));
		var card = api(PROPERTIES, properties(key));
		assertTrue(card.path("mine").asBoolean());
		var directory = api("/sources", null);
		assertEquals(1, directory.at("/sources/0/revision").asInt());
		assertEquals("门店日结", directory.at("/sources/0/name").asString());
		assertEquals(mapping.at("/token"), directory.at("/mappingDrafts/0/token"));
		assertEquals(card, directory.at("/properties/" + key));
		assertEquals("每日九点更新\n退货次日入账", card.path("description").asString());
		var runs = api("/sync-runs", null);
		assertEquals("PROPERTIES", api("/sync-runs?source=" + key, null).at("/runs/0/status").asString());
		assertFalse(runs.toString().contains("退货次日入账"));
		assertFalse(runs.path("states").toString().contains("PROPERTIES"));
		assertEquals(candidate.path("id"), runs.at("/pending/0/id"));
		api("/datasets/publish", Map.of("id", candidate.path("id").asString(), "rollback", false));
		assertEquals(candidate.path("id"), api("/sync-runs", null).at("/active/id"));
	}

	@Test
	void propertiesDoNotResurrectOrOverwriteNewerChanges() throws Exception {
		var key = source();
		var save = properties(key);
		var token = api(PROPERTIES, save).path("token").asString();
		api(PROPERTIES, save, 409);
		save.put("original", "门店日结");
		save.put("mode", "clear");
		api(PROPERTIES, save, 409);
		save.put("token", token);
		save.put("revision", 2);
		api(PROPERTIES, save, 409);
		save.put("revision", 1);
		var cleared = api(PROPERTIES, save);
		assertFalse(cleared.path("assigned").asBoolean());
		assertEquals(cleared, api(PROPERTIES, Map.of("id", key, "original", "门店日结", "name", "门店日结", "description", "每日九点更新\n退货次日入账", "revision", 1, "mode",
			"keep", "token", cleared.path("token").asString())));
		api("/sources", new SourceController.Change("save", key, "账本", "csv", "", true, 0, 1), 409);
		api("/sources", Map.of("action", "delete", "id", key, "paused", false, "intervalMinutes", 0, "revision", 1, "propertyToken", token), 409);
		api("/sources",
			Map.of("action", "delete", "id", key, "paused", false, "intervalMinutes", 0, "revision", 1, "propertyToken", cleared.path("token").asString()));
		assertTrue(api("/sources", null).path("properties").isEmpty());
		api(PROPERTIES, save, 409);
	}

	@Test
	void propertiesDirectoryAndVisibility() throws Exception {
		var key = source();
		String contacts = "/sources?properties=contacts";
		var body = properties(key);
		body.put("mode", "assign");
		body.put("contact", "20");
		api(contacts, Map.of("keyword", "同名"), 403);
		api(PROPERTIES, body, 403);
		listUsers = true;
		api(PROPERTIES, body, 422);
		db.put(0, "policy", "user-20", uid, new Policy("user-20", true, Access.REGIONS, Access.METRICS, true, 0));
		var matches = api(contacts, Map.of("keyword", "同名"));
		assertEquals("20", matches.at("/items/0/id").asString());
		assertFalse(matches.toString().contains("未授权联系方式"));
		for (var other : List.of("21", "22", "23", "24", "26", "30")) {
			body.put("contact", other);
			api(PROPERTIES, body, 422);
		}
		body.put("contact", "20");
		assertEquals("account20", api(PROPERTIES, body).at("/owner/account").asString());
		listUsers = false;
		var hidden = api("/sources", null).at("/properties/" + key);
		assertTrue(hidden.path("assigned").asBoolean());
		assertFalse(hidden.toString().contains("account20"));
		uid = 20;
		assertTrue(api("/sources", null).at("/properties/" + key + "/mine").asBoolean());
		uid = 9;
		api(PROPERTIES, body, 403);
	}

	@Test
	void propertiesRejectAmbiguousNamesAndInvalidInput() throws Exception {
		var key = source();
		source();
		var body = properties(key);
		body.put("description", "x".repeat(301));
		api(PROPERTIES, body, 422);
		body.put("description", "交班说明");
		body.put("mode", "other");
		api(PROPERTIES, body, 422);
		body.put("mode", "keep");
		for (var name : List.of(" ", "bad\nname", "x".repeat(65))) {
			body.put("name", name);
			api(PROPERTIES, body, 422);
		}
		body.put("name", "账本");
		api(PROPERTIES, body);
		var other = source();
		var rename = properties(other);
		rename.put("name", "门店");
		api(PROPERTIES, rename);
		api(PROPERTIES, properties(source()));
		var collision = properties(source());
		collision.put("name", " 门店 ");
		api(PROPERTIES, collision, 422);
		change = true;
		api(PROPERTIES, properties(key), 403);
		change = false;
	}

	private String folder(int version, String parent, String name) throws Exception {
		return api("/sources?folders=true", Map.of("version", version, "action", "create", "name", name, "parent", parent)).path("items").get(version)
			.path("id").asString();
	}

	@Test
	void folderLifecycle() throws Exception {
		var id = source();
		String path = "/sources?folders=true";
		var original = api("/sources", null);
		assertEquals(0, original.at("/folders/version").asInt());
		String root = folder(0, "", "仓库");
		String child = folder(1, root, "上海");
		var move = Map.of("version", 2, "action", "assign", "id", child, "sources", List.of(new SourceFolders.Target(id, 1)));
		assertEquals(child, api(path, move).path("assigned").path(id).asString());
		api(path, move, 409);
		api(path, Map.of("version", 3, "action", "delete", "id", child), 422);
		api(path, Map.of("version", 3, "action", "delete", "id", root), 422);
		api(path, Map.of("version", 3, "action", "edit", "id", child, "parent", "", "name", "华东"));
		assertEquals(original.path("sources"), api("/sources", null).path("sources"));
		api("/sources", new SourceController.Change("delete", id, "账本", "csv", "", false, 0, 1));
		var tree = api("/sources", null).path("folders");
		assertEquals(5, tree.path("version").asInt());
		assertTrue(tree.path("assigned").isEmpty());
		assertEquals(1, api(path, Map.of("version", 5, "action", "delete", "id", child)).path("items").size());
	}

	@Test
	void folderHierarchy() throws Exception {
		String path = "/sources?folders=true";
		String parent = folder(0, "", " Sales ");
		var sub = folder(1, parent, "上海");
		var node = folder(2, sub, "销售");
		node = folder(3, node, "内销");
		node = folder(4, node, "一部");
		api(path, Map.of("version", 5, "action", "create", "name", "子级", "parent", node), 422);
		api(path, Map.of("version", 5, "action", "edit", "name", "新目录", "id", parent, "parent", sub), 422);
		String alt = folder(5, "", "华东");
		api(path, Map.of("version", 6, "action", "edit", "name", "新目录", "id", parent, "parent", alt), 422);
		for (String name : List.of("sales", " ", "a/b", "a\\b", "a\nb", "字".repeat(33))) {
			api(path, Map.of("version", 6, "action", "create", "name", name, "parent", ""), 422);
		}
		api(path, Map.of("version", 6, "action", "create", "name", "名称", "parent", "missing"), 409);
		assertEquals(6, api("/sources", null).at("/folders/items").size());
	}

	@Test
	void folderAtomic() throws Exception {
		String first = source();
		String second = source();
		var id = folder(0, "", "库存");
		String path = "/sources?folders=true";
		var a = new SourceFolders.Target(first, 1);
		for (var other : List.of(new SourceFolders.Target(second, 2), new SourceFolders.Target("missing", 1))) {
			api(path, Map.of("version", 1, "action", "assign", "id", id, "sources", List.of(a, other)), 409);
		}
		api(path, Map.of("version", 1, "action", "assign", "id", id, "sources", List.of(a, a)), 422);
		assertTrue(api("/sources", null).at("/folders/assigned").isEmpty());
		var both = List.of(a, new SourceFolders.Target(second, 1));
		var result = api(path, Map.of("version", 1, "action", "assign", "id", id, "sources", both));
		assertEquals(2, result.path("assigned").size());
		var cleared = api(path, Map.of("version", 2, "action", "assign", "id", "", "sources", List.of(a)));
		assertEquals(1, cleared.path("assigned").size());
		assertEquals(id, cleared.path("assigned").path(second).asString());
	}

	@Test
	void folderScope() throws Exception {
		var id = folder(0, "", "华东");
		var path = "/sources?folders=true";
		db.put(10, "sourceFolders", "tree", 2001, new SourceFolders.Tree(2, List.of(new SourceFolders.Folder("other", "", "外部")), Map.of()));
		assertFalse(api("/sources", null).toString().contains("外部"));
		api(path, Map.of("version", 1, "action", "delete", "id", "other"), 409);
		uid = 4;
		api(path, Map.of("version", 1, "action", "delete", "id", id), 403);
		uid = 2001;
		assertEquals(1, api("/sources", null).at("/folders/items").size());
	}

	@Test
	void folderBounds() throws Exception {
		var tree = java.util.stream.IntStream.range(0, 200).mapToObj(i -> new SourceFolders.Folder("id" + i, "", "区域" + i)).toList();
		db.put(0, "sourceFolders", "tree", 2001, new SourceFolders.Tree(1, tree, Map.of()));
		String path = "/sources?folders=true";
		api(path, Map.of("version", 1, "action", "create", "name", "门店", "parent", ""), 422);
		api(path, Map.of("version", 1, "action", "assign", "id", "", "sources", List.of()), 422);
		api(path, Map.of("version", 1, "action", "assign", "id", "", "sources", java.util.Collections.nCopies(101, new SourceFolders.Target("a", 1))), 422);
		api(path, Map.of("action", "delete", "id", "id1"), 422);
	}

	@Test
	void scheduledReviewKeepsManualCandidatesSeparate() throws Exception {
		String key = source();
		String published = publish(key, "first");
		var service = web.getBean(SourceController.class);
		var check = new SourceController.Validate(key, csv, "first", Map.of(), CONTROL);
		var pending = new SourceController.Validate(key, csv, "next", Map.of(), CONTROL);
		api("/datasets/validate", pending);
		service.prepare(0, 0, check, true);
		var runs = api("/sync-runs?source=" + key, null);
		assertEquals("VERIFIED", runs.path("runs").get(0).path("status").asString());
		assertEquals(1, runs.path("pending").size());
		assertEquals("next", runs.path("pending").get(0).path("batch").asString());
		assertFalse(runs.path("pending").toString().contains("华东"));
		assertNull(db.get(0, "candidate", published, SourceController.Candidate.class));
		api("/sources", new SourceController.Change("save", key, "账本", "csv", "", true, 0, 1));
		assertEquals(0, api("/sync-runs?source=" + key, null).path("pending").size());
		assertEquals(published, api("/sync-runs", null).path("active").path("id").asString());
	}

	@Test
	void directCredentialsAreBoundToSourceAndTarget() throws Exception {
		var service = web.getBean(DirectConnections.class);
		var endpoint = new DirectConnections.Endpoint("postgres", "10.1.2.3", 5432, "sales", "public", "reader");
		var rule = new DirectConnections.Target(0, "postgres", "10.1.2.0/24", 5432);
		var policy = new DirectConnections.Policy(Base64.getEncoder().encodeToString(java.security.SecureRandom.getSeed(32)), List.of(rule));
		var secret = Store.id();
		var draft = new DirectConnections.Draft(endpoint, secret);
		var id = Store.id();
		var masked = new DirectConnections.Draft(endpoint, "");
		Files.writeString(service.policy, db.json.writeValueAsString(policy));
		try {
			var saved = service.prepare(0, id, draft, "sales_view");
			assertFalse(db.json.writeValueAsString(saved).contains(secret));
			db.put(0, "endpoint", saved.ref(), 2001, saved);
			var directory = api("/sources", null).toString();
			assertTrue(directory.contains("10.1.2.3"));
			assertFalse(directory.contains(secret) || directory.contains("sealed") || directory.contains("password"));
			assertEquals(secret, service.resolve(0, service.prepare(0, id, masked, "sales_view")).password());
			assertThrows(ResponseStatusException.class, () -> service.prepare(1, id, masked, "sales_view"));
			assertThrows(ResponseStatusException.class, () -> service.prepare(0, Store.id(), masked, "sales_view"));
			var moved = new DirectConnections.Endpoint("postgres", "10.1.2.4", 5432, "sales", "public", "reader");
			assertThrows(ResponseStatusException.class, () -> service.prepare(0, id, new DirectConnections.Draft(moved, ""), "sales_view"));
			assertThrows(ResponseStatusException.class,
				() -> service.resolve(0, new DirectConnections.Saved(saved.ref(), moved, saved.object(), saved.sealed())));
			assertThrows(ResponseStatusException.class, () -> DirectConnections.address(1, endpoint, List.of(rule)));
			for (var bad : List.of("127.0.0.1", "169.254.1.1", "10.1.3.3", "10.1.2.3:5432/other")) {
				var e = new DirectConnections.Endpoint("postgres", bad, 5432, "sales", "public", "reader");
				api("/sources/test", new Input(null, null, null, new DirectConnections.Draft(e, secret), null), 422);
			}
			api("/sources/metadata", new Input(null, "sales_view", null, masked, Store.id()), 422);
			api("/sources/metadata", new Input(null, "sales_view", null, new DirectConnections.Draft(moved, ""), id), 422);
			api("/sources/metadata", new Input("csv", "sales_view", csv, draft, id), 422);
			api("/sources/metadata", new Input(null, "", null, draft, id), 422);
			api("/sources/preview", new Input(null, "sales_view", null, draft, id), 422);
			assertEquals(saved, db.get(0, "endpoint", saved.ref(), DirectConnections.Saved.class));
			api("/sources", new SourceController.Change("save", null, "复制", saved.ref(), "sales_view", false, 0), 422);
			var src = new SourceController.Source(id, "测试", saved.ref(), "sales_view", false, 0, 1);
			db.put(0, "source", id, 2001, src);
			api("/sources", new SourceController.Change("delete", id, "测试", saved.ref(), "sales_view", false, 0, 1));
			assertNull(db.get(0, "endpoint", saved.ref(), DirectConnections.Saved.class));
		} finally {
			Files.deleteIfExists(service.policy);
		}
	}

	@Test
	void batchSourceRejectsInvalidRequestsBeforeDiscovery() throws Exception {
		var id = source();
		var request = Map.of("source", id, "revision", 1);
		api("/sources?objects=list", request, 422);
		api("/sources?objects=fields", request, 422);
		api("/sources?objects=other", request, 422);
		api("/sources?objects=list", Map.of("source", id, "revision", 2), 409);
		api("/sources?objects=list", Map.of("source", Store.id(), "revision", 1), 409);
		String add = "/sources?objects=add";
		var item = Map.of("name", "库存表", "object", "inventory");
		for (var invalid : List.of(List.of(), List.of(item, item), List.of(item, Map.of("name", " 库存表 ", "object", "other")),
			List.of(item, Map.of("name", "其他", "object", "inventory")), List.of(Map.of("name", "  ", "object", "stock")),
			java.util.stream.IntStream.range(0, 13).mapToObj(i -> Map.of("name", "名称" + i, "object", "daily" + i)).toList())) {
			api(add, Map.of("source", id, "revision", 1, "items", invalid), 422);
		}
		api("/sources", new SourceController.Change("save", id, "账本", "csv", "", true, 0, 1));
		api("/sources?objects=list", Map.of("source", id, "revision", 2), 409);
		assertEquals(1, api("/sources", null).path("sources").size());
		uid = 8;
		api("/sources?objects=list", request, 403);
	}

	@Test
	void batchSourceScopesDuplicatesToDatabaseAndAccount() {
		var spec = new Connections.Spec(0, "postgres", "10.1.2.3", 5432, "sales", "public", "reader", Store.id(), List.of("orders"));
		var target = new DirectConnections.Endpoint("postgres", "10.1.2.3", 5432, "sales", "public", "reader");
		var first = new SourceController.Source("a", "订单", "direct:a", "orders", false, 0, 1);
		var config = new DirectConnections.Saved("direct:a", target, "orders", Store.id());
		var origin = new SourceBatch.Origin(first, spec, config);
		db.put(0, "source", "a", 2001, first);
		db.put(0, "endpoint", "direct:a", 2001, config);
		db.put(0, "source", "b", 2001, new SourceController.Source("b", "库存", "direct:b", "stock", true, 0, 1));
		db.put(0, "endpoint", "direct:b", 2001, new DirectConnections.Saved("direct:b", target, "stock", Store.id()));
		db.put(0, "source", "c", 2001, new SourceController.Source("c", "不同库", "other", "products", false, 0, 1));
		db.put(10, "source", "d", 2001, new SourceController.Source("d", "其他租户", "direct:a", "costs", false, 0, 1));
		assertEquals(Map.of("orders", "订单", "stock", "库存"), SourceBatch.existing(origin, db));
		assertThrows(ResponseStatusException.class, () -> SourceBatch.checkAvailable(origin, db, List.of(new SourceBatch.Item("stock", "重复"))));
		assertThrows(ResponseStatusException.class, () -> SourceBatch.checkAvailable(origin, db, List.of(new SourceBatch.Item("products", "订单"))));
		SourceBatch.checkAvailable(origin, db, List.of(new SourceBatch.Item("products", "产品")));
		var predefined = new SourceBatch.Origin(new SourceController.Source("x", "示例", "other", "products", false, 0, 1), spec, null);
		assertEquals(Map.of("products", "不同库"), SourceBatch.existing(predefined, db));
	}

	@Test
	void diagnoseOnlySavedDatabaseObjects() throws Exception {
		String path = "/sources/test?diagnose=true";
		var csvId = source();
		api(path, new SourceDiagnosis.Request(csvId, 1), 422);
		api(path, Map.of("id", csvId, "revision", 1, "object", "other"), 400);
		var src = new SourceController.Source("x", "测试", "unlisted", "orders", false, 0, 1);
		db.put(10, "source", "x", 2001, src);
		api(path, new SourceDiagnosis.Request("x", 1), 409);
		db.put(0, "source", "x", 2001, src);
		api(path, new SourceDiagnosis.Request("x", 2), 409);
		var result = api(path, new SourceDiagnosis.Request("x", 1));
		assertEquals("REFERENCE", result.path("code").asString());
		assertEquals(1, api("/sources", null).path("diagnostics").size());
		assertEquals(0, db.all(10, SourceDiagnosis.KIND, SourceDiagnosis.Result.class).size());
		api("/sources", new SourceController.Change("save", "x", "测试", "unlisted", "orders", true, 0, 1));
		api(path, new SourceDiagnosis.Request("x", 2), 409);
		assertEquals(0, api("/sources", null).path("diagnostics").size());
	}

	@Test
	void diagnoseDoesNotOverwriteNewerChecks() {
		var service = web.getBean(SourceDiagnosis.class);
		var tx = web.getBean(SourceController.class).tx;
		var source = new SourceController.Source("x", "测试", "missing", "orders", false, 0, 1);
		db.put(0, "source", "x", 2001, source);
		var result = new SourceDiagnosis.Result("x", 1, "REFERENCE", 0, 2, java.time.Instant.now());
		tx.executeWithoutResult(status -> service.commit(0, 2001, source, null, null, result));
		assertThrows(ResponseStatusException.class, () -> tx.executeWithoutResult(status -> service.commit(0, 2001, source, null, null, result)));
		db.put(0, "source", "x", 2001, new SourceController.Source("x", "测试", "missing", "orders", true, 0, 2));
		assertThrows(ResponseStatusException.class, () -> tx.executeWithoutResult(status -> service.commit(0, 2001, source, null, result, result)));
	}

	@Test
	void diagnoseClassifiesWithoutDriverText() {
		Map.of("28000", "AUTH", "28P01", "AUTH", "08001", "NETWORK", "42P01", "OBJECT", "42000", "OBJECT", "3D000", "CONFIG", "HY000", "QUERY")
			.forEach((state, expected) -> {
				var problem = SourceDiagnosis.failure(new java.sql.SQLException("sensitive", state));
				assertEquals(expected, problem.code);
				assertFalse(problem.getMessage().contains("sensitive"));
			});
	}

	@Test
	void renewRejectsUnsupportedAndStaleSources() throws Exception {
		var id = source();
		var path = "/sources?credentials=check";
		var secret = Store.id();
		var item = new SourceCredentials.Item(id, 1);
		var request = new SourceCredentials.Request(List.of(item), secret, null);
		assertFalse(request.toString().contains(secret));
		api(path, request, 422);
		api(path, new SourceCredentials.Request(List.of(item), "", null), 422);
		api(path, new SourceCredentials.Request(List.of(new SourceCredentials.Item(id, 2)), secret, null), 409);
		api(path, new SourceCredentials.Request(List.of(new SourceCredentials.Item(Store.id(), 1)), secret, null), 409);
		api(path, new SourceCredentials.Request(List.of(), secret, null), 422);
		api(path, new SourceCredentials.Request(java.util.Collections.nCopies(13, item), secret, null), 422);
		api("/sources?credentials=apply", request, 422);
		api("/sources?credentials=apply", Map.of("ticket", Store.id()), 409);
		uid = 11;
		api(path, request, 403);
	}

	@Test
	void renewTicketsBindActorTenantPolicyAndExpiry() {
		var service = web.getBean(SourceCredentials.class);
		var actor = new Access.Actor(0, 2001, 51, java.util.Set.of(), null, "v1");
		var stamp = java.time.Instant.now();
		var ticket = new SourceCredentials.Ticket(0, 2001, "v1", stamp.plusSeconds(60), List.of());
		var key = service.retain(ticket);
		for (var other : List.of(new Access.Actor(10, 2001, 51, java.util.Set.of(), null, "v1"), new Access.Actor(0, 2002, 51, java.util.Set.of(), null, "v1"),
			new Access.Actor(0, 2001, 51, java.util.Set.of(), null, "v2"))) {
			assertThrows(ResponseStatusException.class, () -> service.take(key, other));
		}
		var latest = service.retain(ticket);
		assertThrows(ResponseStatusException.class, () -> service.take(key, actor));
		assertEquals(ticket, service.take(latest, actor));
		assertThrows(ResponseStatusException.class, () -> service.take(latest, actor));
		var expired = service.retain(new SourceCredentials.Ticket(0, 2001, "v1", stamp.minusSeconds(1), List.of()));
		assertThrows(ResponseStatusException.class, () -> service.take(expired, actor));
		service.expire();
	}

	@Test
	void renewWritesOnlyMatchedCredentialsAndPreservesState() throws Exception {
		var service = web.getBean(SourceCredentials.class);
		var sourceController = web.getBean(SourceController.class);
		var direct = web.getBean(DirectConnections.class);
		var endpoint = new DirectConnections.Endpoint("postgres", "10.1.2.3", 5432, "sales", "public", "reader");
		var rule = new DirectConnections.Target(0, "postgres", "10.1.2.0/24", 5432);
		Files.writeString(direct.policy, db.json
			.writeValueAsString(new DirectConnections.Policy(Base64.getEncoder().encodeToString(java.security.SecureRandom.getSeed(32)), List.of(rule))));
		var fresh = Store.id();
		var ids = List.of(new SourceCredentials.Item("one", 1), new SourceCredentials.Item("two", 1));
		try {
			for (var item : ids) {
				var name = item.id();
				var saved = direct.prepare(0, name, new DirectConnections.Draft(endpoint, Store.id()), name);
				db.put(0, "endpoint", saved.ref(), 2001, saved);
				db.put(0, "source", name, 2001, new SourceController.Source(name, name, saved.ref(), name, false, 60, 1));
				db.put(0, SourceDiagnosis.KIND, name, 2001, new SourceDiagnosis.Result(name, 1, "AUTH", 0, 5, java.time.Instant.now()));
				db.run(0, name, "FAILED", "上次复核失败");
			}
			var first = db.need(0, "endpoint", "direct:one", DirectConnections.Saved.class);
			var second = db.need(0, "endpoint", "direct:two", DirectConnections.Saved.class);
			assertThrows(ResponseStatusException.class, () -> service.prepare(0, new SourceCredentials.Request(List.of(ids.get(0), ids.get(0)), fresh, null)));
			var entries = service.prepare(0, new SourceCredentials.Request(ids, fresh, null));
			var ticket = new SourceCredentials.Ticket(0, 2001, "v1", java.time.Instant.now().plusSeconds(60), entries);
			db.put(0, "endpoint", second.ref(), 2001, direct.prepare(0, "two", new DirectConnections.Draft(endpoint, Store.id()), "two"));
			assertThrows(ResponseStatusException.class, () -> sourceController.tx.executeWithoutResult(status -> service.write(ticket)));
			assertEquals(first, db.need(0, "endpoint", first.ref(), DirectConnections.Saved.class));
			db.put(0, "endpoint", second.ref(), 2001, second);
			sourceController.tx.executeWithoutResult(status -> service.write(ticket));
			for (var item : ids) {
				var saved = db.need(0, "endpoint", "direct:" + item.id(), DirectConnections.Saved.class);
				assertEquals(fresh, direct.resolve(0, saved).password());
				assertEquals(0, db.all(0, SourceDiagnosis.KIND, SourceDiagnosis.Result.class).size());
				assertEquals(1, db.need(0, "source", item.id(), SourceController.Source.class).revision());
			}
			var runs = api("/sync-runs", null);
			assertFalse(runs.toString().contains(fresh));
			assertTrue(runs.path("latest").toString().contains("CREDENTIALS"));
			assertFalse(runs.path("states").toString().contains("CREDENTIALS"));
			assertTrue(runs.path("states").toString().contains("FAILED"));
			assertThrows(ResponseStatusException.class, () -> sourceController.tx.executeWithoutResult(status -> service.write(ticket)));
		} finally {
			Files.deleteIfExists(direct.policy);
		}
	}

	@Test
	void localFileProbe() throws Exception {
		String data = "门店,备注,库存,空列\r\n0012,\"机密,内容\"\"一\"\"\",5,\r\n0013,\"另起\n一行\",0, \r\n0014,,,\r\n";
		var result = api("/sources/test", new Input("csv", null, data));
		assertEquals(4, result.path("columns").asInt());
		assertEquals(3, result.path("rows").asInt());
		assertEquals(5, result.path("blanks").asInt());
		assertEquals(1, result.path("emptyColumns").asInt());
		assertFalse(result.toString().contains("机密"));
		var table = Connections.csv(data, true);
		assertEquals("0012", table.rows().get(0).get(0));
		assertEquals("机密,内容\"一\"", table.rows().get(0).get(1));
		assertEquals("另起\n一行", table.rows().get(1).get(1));
	}

	@Test
	void localFileEncoding() throws Exception {
		for (var text : List.of("a,b\r\n1,\0002", "\"a\nb\",qty\n1,2", "a,\000b\n1,2")) {
			for (var route : List.of("test", "metadata", "preview")) {
				api("/sources/" + route, new Input("csv", null, text), 422);
			}
		}
		var normalized = "门店编号,数量,备注\r\n0012,12,\"甲,乙;丙\"\r\n0012,8,\"上\n下\"\r\n0015,5,";
		var rows = Connections.csv(normalized, true).rows();
		assertEquals(3, rows.size());
		assertEquals(List.of("0012", "12", "甲,乙;丙"), rows.get(0));
		assertEquals("上\n下", rows.get(1).get(2));
		assertEquals(25, rows.stream().mapToInt(r -> Integer.parseInt(r.get(1))).sum());
		var hidden = api("/sources/preview", new Input("csv", null, normalized));
		assertFalse(hidden.toString().contains("0012"));
	}

	@Test
	void localFileInvalid() throws Exception {
		for (var data : List.of("列1,列2\n", "列1,列1\n1,1", "列1,列2\n1", "列1,\n1,2", "列1\n" + "1\n".repeat(10001))) {
			api("/sources/test", new Input("csv", null, data), 422);
		}
	}

	@Test
	void sourceProfileCountsAndMasks() throws Exception {
		String data = "shop,code\n机密商户,01\n 机密商户 ,1\n  ,A\n,a\n机密商户,B";
		var report = api("/sources/preview?profile=true", Map.of("source", source(), "revision", 1, "file", data, "keys", List.of("shop", "code")));
		assertFalse(report.toString().contains("机密商户"));
		assertEquals(5, report.path("rows").asInt());
		var field = report.path("fields").get(0);
		assertEquals(2, field.path("blanks").asInt());
		assertEquals(1, field.path("counts").path("distinct").asInt());
		assertEquals(0, field.path("counts").path("singletons").asInt());
		assertEquals(2, field.path("counts").path("extra").asInt());
		assertTrue(report.path("fields").get(1).path("counts").path("candidate").asBoolean());
		assertEquals(2, report.path("key").path("missing").asInt());
		assertFalse(report.path("key").path("candidate").asBoolean());
		var masked = api("/sources/preview", new Input("csv", null, data));
		assertEquals("***", masked.path("sample").get(0).get(0).asString());
	}

	@Test
	void sourceProfileCompositeKey() throws Exception {
		String data = "a,b\nX|Y,Z\nX,Y|Z\nX,Z";
		var keys = List.of("a", "b");
		var report = SourceProfile.inspect(Connections.csv(data, true), keys);
		assertTrue(report.fields().stream().noneMatch(f -> f.counts().candidate()));
		assertTrue(report.key().candidate());
		var duplicates = SourceProfile.inspect(Connections.csv(data + "\n X ,Z\nX,Z\nX,Y|Z\n, ", true), keys);
		assertEquals(new SourceProfile.Counts(1, 3, 1, 2, 3, false), duplicates.key());
	}

	@Test
	void sourceProfileNullsAndEmpty() {
		var cols = List.of(new Connections.Column("a", "text", true, ""));
		var keys = List.of("a");
		var empty = SourceProfile.inspect(new Connections.Table(cols, List.of()), keys);
		assertFalse(empty.key().candidate());
		var table = new Connections.Table(cols, List.of(java.util.Collections.singletonList(null), List.of(" "), List.of("0")));
		var result = SourceProfile.inspect(table, keys);
		assertEquals(1, result.fields().get(0).nulls());
		assertEquals(1, result.fields().get(0).blanks());
		assertEquals(new SourceProfile.Counts(2, 1, 1, 0, 0, false), result.key());
	}

	@Test
	void sourceProfileRejectsInvalidInput() throws Exception {
		String path = "/sources/preview?profile=true";
		String key = source();
		for (var keys : List.of(List.of("a", "a"), List.of("b"), List.of("a", "b", "c", "d", "e"))) {
			api(path, Map.of("source", key, "revision", 1, "file", "a\nx", "keys", keys), 422);
		}
		api(path, Map.of("source", key, "revision", 1), 422);
		api(path, Map.of("source", key, "revision", 1, "object", "foreign", "file", csv), 422);
		api(path, Map.of("source", key, "revision", 2, "file", csv), 409);
		api(path, Map.of("source", "missing", "revision", 1, "file", csv), 409);
		api("/sources", new SourceController.Change("save", key, "账本", "csv", "", true, 0, 1));
		api(path, Map.of("source", key, "revision", 2, "file", csv), 409);
		uid = 8;
		api(path, Map.of("source", key, "revision", 2, "file", csv), 403);
	}

	@Test
	void sourceRevisionAndScopedLog() throws Exception {
		String key = source();
		String other = source();
		var same = new SourceController.Change("save", key, "账本", "csv", "", false, 0, 1);
		var renamed = new SourceController.Change("save", key, "收款", "csv", "", false, 0, 1);
		assertEquals(1, api("/sources", same).path("revision").asInt());
		assertEquals(2, api("/sources", renamed).path("revision").asInt());
		api("/sources", same, 409);
		api("/sources", Map.of("action", "delete", "id", key, "revision", 1, "paused", false, "intervalMinutes", 0), 409);
		for (int i = 0; i < 51; i++) {
			db.run(0, other, "FAILED", "隔离记录");
		}
		var one = api("/sync-runs?source=" + key, null);
		assertEquals(2, one.path("runs").size());
		assertEquals("EDITED", one.path("runs").get(0).path("status").asString());
		assertEquals("CREATED", one.path("runs").get(1).path("status").asString());
		var all = api("/sync-runs", null);
		assertEquals(50, all.path("runs").size());
		assertTrue(all.path("latest").toString().contains(key));
		api("/sync-runs?source=missing", null, 409);
	}

	private void commitFile(Map<String, Object> data, int rows, String total) throws Exception {
		var digest = api("/datasets/validate", Map.of("dataset", data)).path("digest").asString();
		data.putAll(Map.of("rows", rows, "total", total, "digest", digest, data.containsKey("batchAction") ? "batchReview" : "correctionReview", digest));
		var saved = api("/datasets/publish", Map.of("dataset", data, "rollback", false));
		var spec = (DatasetModel.Spec) data.get("spec");
		data.put("spec",
			new DatasetModel.Spec(spec.id(), saved.path("version").asInt(), spec.name(), spec.main(), null, true, spec.fields(), List.of(), List.of()));
	}

	private void shipment(Map<String, Object> data, String rows) {
		var spec = (DatasetModel.Spec) data.get("spec");
		data.put("files", Map.of(spec.main().source(), "tenant,code,day,qty\n" + rows));
	}

	private void operation(Map<String, Object> data, String kind, int target) {
		data.remove("files");
		data.remove("replaceVersion");
		data.remove("append");
		data.put("batchAction", new DatasetCorrection.Action(kind, target));
	}

	@Test
	void retractMiddle() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		shipment(data, "0,A,2026-12-03,2");
		commitFile(data, 1, "2");
		operation(data, "remove", 2);
		var preview = api("/datasets/validate", Map.of("dataset", data));
		assertEquals(3, preview.at("/summary/rows").asInt());
		assertEquals("2", preview.at("/summary/totals/0/min").asString());
		assertEquals(1, preview.at("/summary/blanks/2").asInt());
		commitFile(data, 3, "5.2");
		api("/datasets/validate", Map.of("dataset", data), 409);
		operation(data, "restore", 4);
		commitFile(data, 5, "7");
		api("/datasets/validate", Map.of("dataset", data), 409);
		var spec = (DatasetModel.Spec) data.get("spec");
		var history = api("/datasets/validate?imports=true", Map.of("id", spec.id(), "version", 5));
		assertTrue(history.at("/0/editable").asBoolean());
		assertEquals(5, history.at("/1/restoredBy").asInt());
		assertTrue(history.at("/2/editable").asBoolean());
		assertEquals(4, history.at("/3/removedBy").asInt());
		operation(data, "remove", 5);
		commitFile(data, 3, "5.2");
	}

	@Test
	void retractReview() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		var input = Map.of("dataset", data);
		operation(data, "remove", 1);
		api("/datasets/validate", input, 409);
		operation(data, "restore", 2);
		api("/datasets/validate", input, 409);
		operation(data, "remove", 2);
		shipment(data, "0,A,2026-12-01,2");
		api("/datasets/validate", input, 422);
		data.remove("files");
		var digest = api("/datasets/validate", input).path("digest").asString();
		data.putAll(Map.of("rows", 2, "total", "1.8", "digest", digest, "correctionReview", digest));
		var publish = Map.of("dataset", data, "rollback", false);
		api("/datasets/publish", publish, 409);
		data.put("batchReview", digest);
		api("/datasets/publish", publish, 422);
		data.put("total", "3.2");
		api("/datasets/publish", publish);
		api("/datasets/publish", publish, 409);
	}

	@Test
	void retractReplenished() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		operation(data, "remove", 2);
		commitFile(data, 2, "3.2");
		data.remove("batchAction");
		data.put("append", new DatasetAppend(List.of("日期"), "partition"));
		shipment(data, "0,A,2026-12-02,2");
		commitFile(data, 1, "2");
		operation(data, "restore", 3);
		api("/datasets/validate", Map.of("dataset", data), 422);
		operation(data, "remove", 4);
		commitFile(data, 2, "3.2");
		operation(data, "restore", 3);
		commitFile(data, 4, "5");
	}

	@Test
	void retractCorrected() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		data.put("replaceVersion", 2);
		shipment(data, "0,B,2026-12-02,7.5");
		commitFile(data, 1, "7.5");
		operation(data, "remove", 2);
		api("/datasets/validate", Map.of("dataset", data), 409);
		operation(data, "remove", 3);
		commitFile(data, 2, "3.2");
		operation(data, "restore", 4);
		commitFile(data, 3, "10.7");
		data.remove("batchAction");
		data.put("append", new DatasetAppend(List.of("日期"), "partition"));
		data.put("replaceVersion", 5);
		shipment(data, "0,B,2026-12-02,6");
		commitFile(data, 1, "6");
	}

	@Test
	void retractLaterKeys() throws Exception {
		var data = appendData();
		shipment(data, "0,C,2026-12-02,2");
		commitFile(data, 1, "2");
		operation(data, "remove", 2);
		commitFile(data, 2, "3.2");
		data.remove("batchAction");
		data.put("append", new DatasetAppend(List.of("编号"), "partition"));
		shipment(data, "0,C,2026-12-03,1");
		commitFile(data, 1, "1");
		operation(data, "restore", 3);
		api("/datasets/validate", Map.of("dataset", data), 422);
	}

	@Test
	void correctionMiddle() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		shipment(data, "0,A,2026-12-03,2");
		commitFile(data, 1, "2");
		data.put("replaceVersion", 2);
		shipment(data, "0,A,2026-12-02,2.2\n0,B,2026-12-02,4.1\n0,B,2026-12-02,");
		var preview = api("/datasets/validate", Map.of("dataset", data));
		assertEquals(6, preview.at("/summary/rows").asInt());
		assertEquals(2, preview.at("/summary/blanks/2").asInt());
		assertEquals("1.8", preview.at("/receipt/correction/firstTotal").asString());
		assertEquals("4.5", preview.at("/delta/totals/0/value/difference").asString());
		assertEquals("4.1", preview.at("/summary/totals/0/max").asString());
		assertEquals("2", preview.at("/summary/totals/0/min").asString());
		assertFalse(preview.has("part"));
		commitFile(data, 3, "6.3");
		var spec = (DatasetModel.Spec) data.get("spec");
		var history = api("/datasets/validate?imports=true", Map.of("id", spec.id(), "version", 4));
		assertTrue(history.at("/0/editable").asBoolean());
		assertTrue(history.at("/1/editable").asBoolean());
		assertEquals(4, history.at("/2/replacedBy").asInt());
		assertFalse(history.at("/2/editable").asBoolean());
		api("/datasets/validate", Map.of("dataset", data), 409);
		data.put("replaceVersion", 4);
		shipment(data, "0,B,2026-12-02,0.8");
		commitFile(data, 1, "0.8");
		var query = Map.of("id", spec.id(), "version", 5, "measure", "销量", "op", "avg", "group", "", "filter", "", "value", "");
		assertEquals("2", api("/ask", Map.of("dataset", query)).path("total").asString());
	}

	@Test
	void correctionRange() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		data.put("replaceVersion", 2);
		var input = Map.of("dataset", data);
		shipment(data, "0,A,2026-12-03,2");
		assertTrue(api("/datasets/validate", input, 422).toString().contains("范围不一致"));
		shipment(data, "0,A,2026-12-02,2");
		data.put("append", new DatasetAppend(List.of("日期", "编号"), "partition"));
		api("/datasets/validate", input, 422);
		data.remove("append");
		api("/datasets/validate", input, 422);
		data.put("append", new DatasetAppend(List.of("日期"), "partition"));
		var digest = api("/datasets/validate", input).path("digest").asString();
		data.putAll(Map.of("digest", digest, "total", "2", "rows", 1));
		var publish = Map.of("dataset", data, "rollback", false);
		api("/datasets/publish", publish, 409);
		data.put("correctionReview", digest);
		data.put("total", "5.2");
		api("/datasets/publish", publish, 422);
		data.put("total", "2");
		api("/datasets/publish", publish);
		api("/datasets/publish", publish, 409);
	}

	@Test
	void correctionBoundaries() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		data.put("replaceVersion", 1);
		api("/datasets/validate", Map.of("dataset", data), 409);
		data.put("replaceVersion", 2);
		uid = 4;
		api("/datasets/validate", Map.of("dataset", data), 403);
		uid = 2001;
		data.remove("replaceVersion");
		var rule = data.remove("append");
		commitFile(data, 2, "1.8");
		data.put("append", rule);
		data.put("replaceVersion", 2);
		api("/datasets/validate", Map.of("dataset", data), 409);
	}

	@Test
	void correctionLaterKeys() throws Exception {
		var data = appendData();
		commitFile(data, 2, "1.8");
		var day = data.put("append", new DatasetAppend(List.of("编号"), "partition"));
		shipment(data, "0,C,2026-12-03,2");
		commitFile(data, 1, "2");
		data.put("append", day);
		data.put("replaceVersion", 2);
		shipment(data, "0,C,2026-12-02,1");
		assertTrue(api("/datasets/validate", Map.of("dataset", data), 422).toString().contains("后续批次"));
		shipment(data, "0,A,2026-12-02,1");
		commitFile(data, 1, "1");
		data.put("replaceVersion", 4);
		shipment(data, "0,C,2026-12-02,3");
		assertTrue(api("/datasets/validate", Map.of("dataset", data), 422).toString().contains("后续批次"));
	}

	private Map<String, Object> qualityData(String role, String rows, DatasetQuality quality) throws Exception {
		String id = source();
		var rel = new DatasetModel.Relation(id, 1, "tenant", false, "");
		var fields = List.of(new DatasetModel.Field(false, "code", "编号", "text", "sum", id), new DatasetModel.Field(false, "day", "日期", role, "sum", id),
			new DatasetModel.Field(false, "qty", "销量", "number", "sum", id));
		var spec = new DatasetModel.Spec(null, 0, "销量", rel, null, true, fields, List.of(), List.of(), null, quality);
		var data = new java.util.HashMap<String, Object>();
		data.put("spec", spec);
		data.put("files", Map.of(id, "tenant,code,day,qty\n" + rows));
		return data;
	}

	private JsonNode qualityPreview(Map<String, Object> data, int rows, String total) throws Exception {
		var report = api("/datasets/validate", Map.of("dataset", data));
		data.putAll(Map.of("rows", rows, "total", total, "digest", report.path("digest").asString()));
		return report;
	}

	private Map<String, Object> qualityHead() throws Exception {
		var data = qualityData("day", "0,A,2026-12-01,0\n0,B,2026-12-02,4", new DatasetQuality(List.of("编号"), List.of("销量"), null));
		var preview = qualityPreview(data, 2, "4");
		assertTrue(preview.at("/quality/passed").asBoolean());
		assertFalse(preview.path("qualityChanged").asBoolean());
		var published = api("/datasets/publish", Map.of("dataset", data, "rollback", false));
		assertEquals("编号", published.at("/spec/quality/unique/0").asString());
		var spec = (DatasetModel.Spec) data.get("spec");
		data.put("spec", new DatasetModel.Spec(published.path("id").asString(), 1, "销量", spec.main(), null, true, spec.fields(), List.of(), List.of(), null,
			spec.quality()));
		return data;
	}

	@Test
	void qualityCounts() throws Exception {
		var rule = new DatasetQuality(List.of("编号"), List.of("销量", "日期"), new DatasetQuality.Window("日期", "2026-12-01", "2026-12-31"));
		var data = qualityData("day", "0,private-key,2026-12-01,0\n0,private-key,2026-12-01,2\n0,private-key,2027-01-01,3\n0,,,", rule);
		var report = qualityPreview(data, 4, "5").path("quality");
		assertFalse(report.path("passed").asBoolean());
		assertFalse(report.toString().contains("private-key"));
		assertEquals(4, report.path("rows").asInt());
		assertEquals(2, report.at("/items/0/duplicates").asInt());
		assertEquals(1, report.at("/items/0/missing").asInt());
		assertEquals(1, report.at("/items/1/missing").asInt());
		assertEquals(1, report.at("/items/2/missing").asInt());
		assertEquals(1, report.at("/items/3/outside").asInt());
		assertEquals(1, report.at("/items/3/missing").asInt());
		data.put("qualityReview", data.get("digest"));
		api("/datasets/publish", Map.of("dataset", data, "rollback", false), 422);
	}

	@Test
	void qualityGuards() throws Exception {
		for (var rule : List.of(new DatasetQuality(List.of(), List.of(), null), new DatasetQuality(List.of("销量"), List.of(), null),
			new DatasetQuality(List.of("编号", "编号"), List.of(), null), new DatasetQuality(List.of(), List.of("tenant"), null),
			new DatasetQuality(List.of(), List.of(), new DatasetQuality.Window("编号", "2026-01-01", "2026-12-01")),
			new DatasetQuality(List.of(), List.of(), new DatasetQuality.Window("日期", "2026-12-01", "2026-02-29")),
			new DatasetQuality(List.of(), List.of(), new DatasetQuality.Window("日期", "2026-12-01", "2026-01-01")))) {
			var data = qualityData("day", "0,A,2026-12-01,1", rule);
			api("/datasets/validate", Map.of("dataset", data), 422);
		}
	}

	@Test
	void qualityWindow() throws Exception {
		var rules = new DatasetQuality(List.of("编号", "日期"), List.of(), new DatasetQuality.Window("日期", "2026-11", "2026-12"));
		var good = qualityData("month", "0,A,2026-11-30,3\n0,A,2026-12-31,7", rules);
		assertTrue(qualityPreview(good, 2, "10").at("/quality/passed").asBoolean());
		var bad = qualityData("month", "0,A,2026-12-01,3\n0,A,2026-12-31,7", rules);
		assertEquals(1, qualityPreview(bad, 2, "10").at("/quality/items/0/duplicates").asInt());
		api("/datasets/publish", Map.of("dataset", bad, "rollback", false), 422);
		var altered = (DatasetModel.Spec) good.get("spec");
		good.put("spec", new DatasetModel.Spec(null, 0, "销量", altered.main(), null, true, altered.fields(), List.of(), List.of()));
		api("/datasets/publish", Map.of("dataset", good, "rollback", false), 409);
	}

	@Test
	void qualityChange() throws Exception {
		var data = qualityHead();
		var spec = (DatasetModel.Spec) data.get("spec");
		assertFalse(qualityPreview(data, 2, "4").path("qualityChanged").asBoolean());
		String prior = data.get("digest").toString();
		data.put("spec", new DatasetModel.Spec(spec.id(), 1, "销量", spec.main(), null, true, spec.fields(), List.of(), List.of()));
		assertTrue(qualityPreview(data, 2, "4").path("qualityChanged").asBoolean());
		var submit = Map.of("dataset", data, "rollback", false);
		api("/datasets/publish", submit, 409);
		data.put("qualityReview", prior);
		api("/datasets/publish", submit, 409);
		data.put("qualityReview", data.get("digest"));
		assertEquals(2, api("/datasets/publish", submit).path("version").asInt());
	}

	@Test
	void qualityAppend() throws Exception {
		var data = qualityHead();
		var spec = (DatasetModel.Spec) data.get("spec");
		data.put("append", new DatasetAppend(List.of("日期"), "partition"));
		String id = spec.main().source();
		data.put("files", Map.of(id, "tenant,code,day,qty\n0,A,2026-12-03,1"));
		var report = qualityPreview(data, 1, "1").path("quality");
		assertEquals(3, report.path("rows").asInt());
		assertEquals(1, report.at("/items/0/duplicates").asInt());
		var submit = Map.of("dataset", data, "rollback", false);
		api("/datasets/publish", submit, 422);
		data.put("spec", new DatasetModel.Spec(spec.id(), 1, "销量", spec.main(), null, true, spec.fields(), List.of(), List.of()));
		api("/datasets/validate", Map.of("dataset", data), 422);
		data.put("spec", spec);
		data.put("files", Map.of(id, "tenant,code,day,qty\n0,C,2026-12-03,1"));
		assertTrue(qualityPreview(data, 1, "1").at("/quality/passed").asBoolean());
		assertEquals(3, api("/datasets/publish", submit).at("/summary/rows").asInt());
	}

	private static final String VERSIONS = "/datasets/validate?versions=";
	private static final String RESTORE = "/datasets/publish?versions=restore";

	private Map<String, Object> restoreInput(String id) throws Exception {
		String digest = api(VERSIONS + "preview", Map.of("id", id, "version", 2, "target", 1)).path("digest").asString();
		return new java.util.HashMap<>(
			Map.of("id", id, "version", 2, "target", 1, "digest", digest, "reason", "按结账单恢复", "confirm", true, "rows", 3, "total", "107"));
	}

	@Test
	void restoreSnapshot() throws Exception {
		var data = appendData();
		String id = ((DatasetModel.Spec) data.get("spec")).id();
		data.put("digest", api("/datasets/validate", Map.of("dataset", data)).path("digest").asString());
		data.put("total", "1.8");
		api("/datasets/publish", Map.of("dataset", data, "rollback", false));
		var input = restoreInput(id);
		api(RESTORE, input, 422);
		input.putAll(Map.of("rows", 2, "total", "3.20"));
		var restored = api(RESTORE, input);
		assertEquals(3, restored.path("version").asInt());
		assertEquals(2, restored.at("/summary/rows").asInt());
		assertEquals(3, db.need(0, DatasetSchema.KIND, id, DatasetSchema.class).version());
		assertEquals(db.need(0, "datasetValues", id + ":1", DatasetModel.Snapshot.class), db.need(0, "datasetValues", id + ":3", DatasetModel.Snapshot.class));
		var page = api(VERSIONS + "list", Map.of("id", id, "version", 3));
		assertEquals("按结账单恢复", page.at("/entries/0/note/reason").asString());
		assertEquals("批次追加", page.at("/entries/1/operation").asString());
		assertFalse(api("/datasets/validate?imports=true", Map.of("id", id, "version", 3)).at("/1/editable").asBoolean());
		api(RESTORE, input, 409);
	}

	@Test
	void restoreGuards() throws Exception {
		var id = vocabularySource();
		transferVersion("?dataset=" + id, true);
		var input = restoreInput(id);
		uid = 3;
		api(VERSIONS + "list", input, 403);
		api(VERSIONS + "preview", input, 403);
		api(RESTORE, input, 403);
		uid = 2001;
		for (var key : List.of("confirm", "reason", "rows", "total")) {
			var copy = new java.util.HashMap<>(input);
			copy.remove(key);
			api(RESTORE, copy, 422);
		}
		String digest = (String) input.put("digest", "changed");
		api(RESTORE, input, 409);
		input.put("digest", digest);
		var result = api(RESTORE, input);
		assertEquals(0, result.at("/spec/readers").size());
		assertEquals("仓库", result.at("/spec/fields/1/label").asString());
		assertNull(db.get(0, DatasetSchema.KIND, id, DatasetSchema.class));
	}

	@Test
	void restorePages() throws Exception {
		String id = vocabularySource();
		String route = "?dataset=" + id;
		for (int i = 0; i < 11; i++) {
			transferVersion(route, true);
		}
		assertTrue(api(VERSIONS + "list", Map.of("id", id, "version", 12)).path("more").asBoolean());
		var page = api(VERSIONS + "list", Map.of("id", id, "version", 12, "page", 2));
		assertEquals(2, page.path("entries").size());
		assertEquals(1, page.at("/entries/1/version").asInt());
		api(VERSIONS + "list", Map.of("id", id, "version", 12, "page", 3), 422);
		transferVersion(route, false);
		transferVersion(route, true);
		assertEquals(1, api(VERSIONS + "list", Map.of("id", id, "version", 14)).path("entries").size());
		api(VERSIONS + "preview", Map.of("id", id, "version", 14, "target", 12), 409);
		api(VERSIONS + "preview", Map.of("id", id, "version", 14, "target", 14), 422);
	}

	@Test
	void restoreQuality() throws Exception {
		var data = appendData();
		var s = (DatasetModel.Spec) data.get("spec");
		data.remove("append");
		data.put("spec", new DatasetModel.Spec(s.id(), 1, s.name(), s.main(), null, true, s.fields(), s.readers(), s.links(), null,
			new DatasetQuality(List.of(), List.of("销量"), null)));
		data.put("digest", api("/datasets/validate", Map.of("dataset", data)).path("digest").asString());
		data.put("total", "1.8");
		api("/datasets/publish", Map.of("dataset", data, "rollback", false));
		var input = restoreInput(s.id());
		input.putAll(Map.of("rows", 2, "total", "3.2"));
		assertEquals(1, api(VERSIONS + "preview", input).at("/quality/items/0/missing").asInt());
		api(RESTORE, input, 422);
		assertEquals(2, db.need(0, Datasets.HEAD, s.id(), Datasets.Head.class).version());
	}

	@Test
	void restorePolicy() throws Exception {
		var id = vocabularySource();
		transferVersion("?dataset=" + id, true);
		var input = restoreInput(id);
		db.put(0, DatasetScope.KIND, id, uid, new DatasetScope.State(2, "updated", List.of()));
		api(RESTORE, input, 409);
		input = restoreInput(id);
		db.remove(0, "datasetValues", id + ":1");
		api(RESTORE, input, 409);
	}

	private Map<String, Object> appendData() throws Exception {
		String id = source();
		var rel = new DatasetModel.Relation(id, 1, "tenant", false, "");
		var fields = List.of(new DatasetModel.Field(false, "code", "编号", "text", "sum", id), new DatasetModel.Field(false, "day", "日期", "day", "sum", id),
			new DatasetModel.Field(false, "qty", "销量", "number", "sum", id));
		var spec = new DatasetModel.Spec(null, 0, "分店销量", rel, null, true, fields, List.of(), List.of());
		var data = new java.util.HashMap<String, Object>();
		data.put("spec", spec);
		data.put("files", Map.of(id, "tenant,code,day,qty\n0,A,2026-12-01,3.2\n0,B,2026-12-01,"));
		data.putAll(Map.of("digest", api("/datasets/validate", Map.of("dataset", data)).path("digest").asString(), "total", "3.2", "rows", 2));
		String dataset = api("/datasets/publish", Map.of("dataset", data, "rollback", false)).path("id").asString();
		data.put("spec", new DatasetModel.Spec(dataset, 1, spec.name(), rel, null, true, fields, List.of(), List.of()));
		data.put("append", new DatasetAppend(List.of("日期"), "partition"));
		data.put("files", Map.of(id, "day,tenant,code,qty\n2026-12-02,0,A,1.8\n2026-12-02,0,B,0"));
		return data;
	}

	@Test
	void datasetAppendPublish() throws Exception {
		var data = appendData();
		var spec = (DatasetModel.Spec) data.get("spec");
		var input = Map.of("dataset", data, "rollback", false);
		var now = api("/datasets/validate", Map.of("dataset", data));
		assertEquals(4, now.at("/summary/rows").asInt());
		assertEquals(1, now.at("/summary/blanks/2").asInt());
		assertEquals(1, now.at("/receipt/partitions").asInt());
		assertEquals(2, now.at("/delta/added").asInt());
		assertEquals("1.8", now.at("/delta/totals/0/value/difference").asString());
		data.put("digest", now.path("digest").asString());
		api("/datasets/publish", input, 422);
		data.put("total", "1.8");
		assertEquals(4, api("/datasets/publish", input).at("/summary/rows").asInt());
		api("/datasets/publish", input, 409);
		var recent = api("/datasets/validate?imports=true", Map.of("id", spec.id(), "version", 2));
		assertEquals(2, recent.size());
		assertEquals(2, recent.at("/0/receipt/rows").asInt());
		assertEquals(1, recent.at("/1/version").asInt());
		assertFalse(recent.toString().contains("tenant"));
		var query = Map.of("id", spec.id(), "version", 2, "measure", "销量", "op", "avg", "group", "", "filter", "", "value", "");
		assertEquals("1.666667", api("/ask", Map.of("dataset", query)).path("total").asString());
		data.put("spec", new DatasetModel.Spec(spec.id(), 2, spec.name(), spec.main(), null, true, spec.fields(), List.of(), List.of()));
		api("/datasets/validate", Map.of("dataset", data), 422);
		data.put("files", Map.of(spec.main().source(), "tenant,code,day,qty\n0,C,2026-12-03,4"));
		var third = api("/datasets/validate", Map.of("dataset", data));
		assertEquals(5, third.at("/summary/rows").asInt());
		assertEquals("4", third.at("/delta/totals/0/value/difference").asString());
	}

	@Test
	void datasetAppendGuards() throws Exception {
		var data = appendData();
		var spec = (DatasetModel.Spec) data.get("spec");
		var input = Map.of("dataset", data);
		var history = Map.of("id", spec.id(), "version", 1);
		uid = 4;
		api("/datasets/validate?imports=true", history, 403);
		api("/datasets/validate", input, 403);
		uid = 2001;
		data.put("digest", api("/datasets/validate", input).path("digest").asString());
		var publish = Map.of("dataset", data, "rollback", false);
		data.put("total", "1.8");
		data.remove("append");
		api("/datasets/publish", publish, 409);
		data.put("append", new DatasetAppend(List.of("日期", "编号"), "unique"));
		api("/datasets/publish", publish, 409);
		data.put("spec", new DatasetModel.Spec(spec.id(), 1, spec.name(), spec.main(), null, true, List.of(spec.fields().get(1), spec.fields().get(2)),
			List.of(), List.of()));
		api("/datasets/validate", input, 422);
		data.put("spec", spec);
		data.put("files", Map.of(spec.main().source(), "tenant,code,day,qty\n10,C,2026-12-02,1"));
		api("/datasets/validate", input, 422);
		data.put("files", Map.of(spec.main().source(), "tenant,code,day,qty\n0,,2026-12-02,1"));
		api("/datasets/validate", input, 422);
	}

	@Test
	void datasetAppendKeys() throws Exception {
		var data = appendData();
		var spec = (DatasetModel.Spec) data.get("spec");
		var input = Map.of("dataset", data);
		for (var key : List.of(List.of("销量"), List.of("编号", "编号"), List.of("tenant"), List.of("编号"))) {
			data.put("append", new DatasetAppend(key, "partition"));
			api("/datasets/validate", input, 422);
		}
		data.put("append", new DatasetAppend(List.of("日期"), "unique"));
		api("/datasets/validate", input, 422);
		data.put("append", new DatasetAppend(List.of("日期", "编号"), "unique"));
		assertEquals(2, api("/datasets/validate", input).at("/receipt/partitions").asInt());
		data.put("files", Map.of(spec.main().source(), "tenant,code,day,qty\n0,C,2026-12-02,1\n0,C,2026-12-02,2"));
		api("/datasets/validate", input, 422);
		data.put("append", new DatasetAppend(List.of("日期"), "partition"));
		assertEquals(3, api("/datasets/validate", input).at("/summary/groups").asInt());
	}

	@Test
	void datasetAppendBounds() throws Exception {
		var data = appendData();
		var id = ((DatasetModel.Spec) data.get("spec")).main().source();
		var input = Map.of("dataset", data);
		data.put("files", Map.of(id, "tenant,code,day,qty\n" + "0,C,2026-12-02,1\n".repeat(9999)));
		assertTrue(api("/datasets/validate", input, 422).toString().contains("10000"));
		var csv = new StringBuilder("tenant,code,day,qty\n");
		for (int i = 0; i < 1999; i++) {
			csv.append("0,C").append(i).append(",2026-12-02,1\n");
		}
		data.put("files", Map.of(id, csv.toString()));
		assertTrue(api("/datasets/validate", input, 422).toString().contains("2000"));
	}

	private Map<String, Object> deltaData() throws Exception {
		String src = source();
		var fields = List.of(new DatasetModel.Field(false, "shop", "门店", "text", "sum", src), new DatasetModel.Field(false, "qty", "库存量", "number", "sum", src),
			new DatasetModel.Field(false, "area", "区域", "text", "sum", src));
		var rel = new DatasetModel.Relation(src, 1, "tenant", false, "");
		var spec = new DatasetModel.Spec(null, 0, "分店库存", rel, null, true, fields, List.of(), List.of());
		var data = new java.util.HashMap<String, Object>();
		data.put("spec", spec);
		data.put("files", Map.of(src, "tenant,shop,qty,area\n0,甲,0.10,东\n0,甲,0.20,西\n0,甲,,西\n0,乙,4,东\n0,,0,西\n0,丙,1,西"));
		var preview = api("/datasets/validate", Map.of("dataset", data));
		assertTrue(preview.path("delta").isNull() || !preview.has("delta"));
		data.putAll(Map.of("rows", 6, "total", "5.3", "digest", preview.path("digest").asString()));
		String id = api("/datasets/publish", Map.of("dataset", data, "rollback", false)).path("id").asString();
		data.put("spec", new DatasetModel.Spec(id, 1, "分店库存", rel, null, true, List.of(fields.get(2), fields.get(1), fields.get(0)), List.of(), List.of()));
		data.put("files", Map.of(src, "tenant,shop,qty,area\n0,甲,0.3,西\n0,甲,0.30,东\n0,甲,,西\n0,乙,3.7,东\n0,,0.00,西\n0,新店机密,1,西"));
		return data;
	}

	@Test
	void datasetDeltaTotals() throws Exception {
		var data = deltaData();
		var result = api("/datasets/validate", Map.of("dataset", data)).path("delta");
		assertEquals("0", result.at("/totals/0/value/difference").asString());
		assertEquals(1, result.path("added").asInt());
		assertEquals(1, result.path("removed").asInt());
		assertEquals(3, result.path("changed").asInt());
		assertEquals(1, result.path("same").asInt());
		assertFalse(result.toString().contains("新店机密"));
		assertFalse(result.toString().contains("甲"));
		data.put("digest", api("/datasets/validate", Map.of("dataset", data)).path("digest").asString());
		var rows = api("/datasets/validate?compare=true", Map.of("dataset", data, "axis", "门店", "measure", "库存量", "op", "avg"));
		assertEquals(5, rows.size());
		assertFalse(rows.toString().contains("新店机密"));
		var store = rows.valueStream().filter(r -> "甲".equals(r.path("label").asString(""))).findFirst().orElseThrow();
		assertEquals("0.15", store.at("/value/before").asString());
		assertEquals("0.3", store.at("/value/after").asString());
		assertEquals("0.15", store.at("/value/difference").asString());
		assertEquals(2, store.at("/value/validAfter").asInt());
		assertEquals(3, store.path("afterRows").asInt());
	}

	@Test
	void datasetDeltaGuards() throws Exception {
		var data = deltaData();
		String path = "/datasets/validate?compare=true";
		var input = Map.of("dataset", data, "axis", "区域", "measure", "库存量", "op", "max");
		api(path, input, 409);
		data.put("digest", api("/datasets/validate", Map.of("dataset", data)).path("digest").asString());
		api(path, input);
		api(path, Map.of("dataset", data, "axis", "tenant", "measure", "库存量", "op", "sum"), 422);
		api(path, Map.of("dataset", data, "axis", "区域", "measure", "库存量", "op", "sql"), 422);
		uid = 4;
		api(path, input, 403);
		uid = 2001;
		var files = data.get("files");
		var spec = (DatasetModel.Spec) data.get("spec");
		data.put("files", Map.of(spec.main().source(), "tenant,shop,qty,area\n0,甲,5.3,西"));
		api(path, input, 409);
		data.put("files", files);
		api("/datasets/publish", Map.of("dataset", data, "rollback", false));
		api(path, input, 409);
	}

	@Test
	void datasetDeltaDefinition() throws Exception {
		var data = deltaData();
		var spec = (DatasetModel.Spec) data.get("spec");
		var changed = List.of(spec.fields().get(0), spec.fields().get(1));
		data.put("spec", new DatasetModel.Spec(spec.id(), 1, spec.name(), spec.main(), null, true, changed, List.of(), List.of()));
		var preview = api("/datasets/validate", Map.of("dataset", data));
		assertTrue(preview.at("/delta/reason").asString().contains("口径"));
		assertFalse(preview.at("/delta/inspect").asBoolean());
		data.put("digest", preview.path("digest").asString());
		api("/datasets/validate?compare=true", Map.of("dataset", data, "axis", "区域", "measure", "库存量", "op", "min"), 422);
	}

	@Test
	void generalPublishAndDrift() throws Exception {
		String previous = publish(source(), "baseline");
		String main = source();
		String lookup = source();
		var columns = List.of(new DatasetModel.Field(true, "loc", "仓库", "text", ""), new DatasetModel.Field(false, "day", "月份", "month", ""),
			new DatasetModel.Field(false, "cost", "成本", "number", "avg"));
		var spec = new DatasetModel.Spec(null, 0, "采购", new DatasetModel.Relation(main, 1, "tenant", false, "code"),
			new DatasetModel.Relation(lookup, 1, "tenant", false, "id"), true, columns, List.of());
		String file = "tenant,code,day,cost,hidden\n0,1,2026-01-01,2.17,秘密\n0,1,2026-01-11,1.83,秘密\n0,2,2026-02-01,8,秘密\n0,2,2026-02-02,,秘密";
		String right = "tenant,id,loc\n0,1, 上海 \n0,2,杭州";
		var build = new java.util.HashMap<String, Object>();
		build.put("spec", spec);
		build.put("file", file);
		build.put("lookupFile", right);
		var submit = Map.of("dataset", build, "rollback", false);
		String path = "/datasets/publish";
		String validate = "/datasets/validate";
		var checked = api(validate, Map.of("dataset", build));
		assertFalse(checked.toString().contains("秘密"));
		assertFalse(checked.toString().contains("上海"));
		assertEquals(2, checked.at("/summary/groups").asInt());
		assertEquals(1, checked.at("/summary/blanks/2").asInt());
		build.put("digest", checked.path("digest").asString());
		build.put("rows", 4);
		build.put("total", "12.01");
		api(path, submit, 422);
		build.put("total", "12");
		build.put("file", file.replace(",8,", ",9,"));
		api(path, submit, 409);
		build.put("file", file);
		for (String bad : List.of(right + "\n0,2,北京", right.replace("0,2", "9,2"), right.replace("0,2", "0,3"))) {
			build.put("lookupFile", bad);
			api(validate, Map.of("dataset", build), 422);
		}
		build.put("lookupFile", right);
		var saved = api(path, submit);
		String id = saved.path("id").asString();
		var usage = api("/sources", null).path("usage");
		assertFalse(usage.path(lookup).path("restricted").asBoolean());
		assertEquals(64, usage.path(main).path("stamp").asString().length());
		assertEquals(usage.path(main), usage.path(lookup));
		var pause = Map.of("action", "save", "id", main, "name", "账本", "revision", 1, "ref", "csv", "paused", true, "intervalMinutes", 0, "impactStamp",
			"none");
		api("/sources", pause, 409);
		assertEquals(1, api("/catalog", null).path("datasets").size());
		assertEquals("baseline", api("/catalog", null).at("/active/batch").asString());
		api("/sources", new SourceController.Change("delete", lookup, "档案", "csv", "", false, 0, 1), 409);
		var select = new Datasets.Selection(id, 1, "成本", "", "", "", "");
		var result = api("/ask", Map.of("dataset", select, "text", "按仓库统计平均成本"));
		assertEquals("4", result.path("total").asString());
		assertEquals(2, result.path("groups").size());
		assertEquals(4, result.path("rows").asInt());
		assertFalse(result.toString().contains("秘密"));
		var filtered = new Datasets.Selection(id, 1, "成本", "sum", "月份", "仓库", "上海");
		assertEquals("2026-01", api("/ask", Map.of("dataset", filtered)).at("/groups/0/label").asString());
		api("/ask", Map.of("dataset", select, "text", "上海仓库的成本"), 422);
		api("/ask", Map.of("dataset", select, "text", "平均最大成本"), 422);
		api("/ask", Map.of("dataset", select, "text", "平均记录数"), 422);
		api("/ask", Map.of("dataset", select, "parent", previous), 422);
		var prior = new DatasetModel.Spec(id, 1, spec.name(), spec.main(), spec.lookup(), true, columns, List.of());
		build.put("spec", prior);
		var directory = api("/sources", null).path("schemas").path(id);
		assertEquals(1, directory.path("version").asInt());
		assertEquals("文本", directory.path("types").path(main).path("cost").asString());
		assertFalse(directory.toString().contains("hidden"));
		assertTrue(api("/catalog", null).path("schemas").isMissingNode());
		assertFalse(api(validate, Map.of("dataset", build)).path("missingBaseline").asBoolean());
		db.remove(0, DatasetSchema.KIND, id);
		var legacy = api(validate, Map.of("dataset", build));
		assertTrue(legacy.path("missingBaseline").asBoolean());
		assertEquals(0, legacy.path("typeChanges").size());
		assertEquals("4", api("/ask", Map.of("dataset", select)).path("total").asString());
		var withdraw = Map.of("dataset", build, "rollback", false, "operation", "withdraw");
		api(path, withdraw);
		assertTrue(api("/sources", null).path("usage").path(main).isMissingNode());
		var stale = new java.util.HashMap<String, Object>(pause);
		stale.put("impactStamp", usage.path(main).path("stamp").asString());
		api("/sources", stale, 409);
		api("/sources", pause);
		assertEquals(0, api("/catalog", null).path("datasets").size());
		api("/ask", Map.of("dataset", select), 403);
		api(path, withdraw, 409);
		assertEquals(2, db.all(0, "datasetVersion", Datasets.Head.class).size());
		assertFalse(db.all(0, "datasetValues", DatasetModel.Snapshot.class).toString().contains("秘密"));
	}

	private DatasetScope.Rule scopeRule(String subject, boolean active, List<String> values, List<String> hidden, List<String> masked) {
		return new DatasetScope.Rule(subject, active, null, values.isEmpty() ? List.of() : List.of(new DatasetScope.Filter("仓库", values)), hidden, masked);
	}

	private JsonNode grantScope(String id, DatasetScope.Rule rule, String other) throws Exception {
		String endpoint = "/policies?dataset=" + id;
		String base = api(endpoint, null).at("/state/revision").asString();
		var form = new DatasetPolicies.Form(1, base, rule, other, "");
		var preview = api(endpoint + "&action=preview", form);
		api(endpoint + "&action=apply", form, 409);
		var signed = new DatasetPolicies.Form(1, base, rule, other, preview.path("stamp").asString());
		api(endpoint + "&action=apply", signed);
		api(endpoint + "&action=apply", signed, 409);
		return preview.path("decision");
	}

	private void pairAccess(String key, int minimum) {
		db.put(0, "policy", key, uid, new Policy(key, true, Access.REGIONS, Access.METRICS, true, minimum));
	}

	@Test
	void pairEqualCountsAndDifferentRows() throws Exception {
		String id = vocabularySource();
		listUsers = true;
		pairAccess("user-20", 0);
		pairAccess("user-25", 0);
		var none = List.<String> of();
		grantScope(id, scopeRule("org-51", true, List.of("上海"), none, List.of("仓库")), "");
		grantScope(id, new DatasetScope.Rule("user-25", true, null, List.of(new DatasetScope.Filter("档位", List.of("普通"))), List.of("库存金额"), List.of("仓库")), "");
		String path = "/policies?dataset=" + id;
		var before = api(path, null);
		var base = before.at("/state/revision").asString();
		var pair = api(path + "&action=comparePeople", new DatasetInspection.Pair("user-20", "user-25", 1, base)).path("comparison");
		assertEquals("仅主组织", pair.at("/left/range/source").asString());
		assertEquals("仅个人", pair.at("/right/range/source").asString());
		assertEquals(2, pair.at("/left/range/rows").asInt());
		assertEquals(2, pair.at("/right/range/rows").asInt());
		assertEquals(1, pair.path("common").asInt());
		assertEquals(1, pair.path("leftOnly").asInt());
		assertEquals(1, pair.path("rightOnly").asInt());
		assertEquals("库存金额", pair.at("/right/range/hidden/0").asString());
		for (String word : List.of("samples", "上海", "普通", "未授权联系方式", "个人姓名")) {
			assertFalse(pair.toString().contains(word));
		}
		assertEquals(before, api(path, null));
	}

	@Test
	void pairWeightsAndMinimum() throws Exception {
		String id = vocabularySource("0,30,上海,普通,12\n0,58,上海,普通,8\n0,19,杭州,普通,5");
		listUsers = true;
		pairAccess("user-20", 2);
		pairAccess("user-27", 0);
		grantScope(id, scopeRule("org-51", true, List.of(), List.of(), List.of()), "");
		String path = "/policies?dataset=" + id;
		var base = api(path, null).at("/state/revision").asString();
		var input = new DatasetInspection.Pair("user-20", "user-27", 1, base);
		var pair = api(path + "&action=comparePeople", input).path("comparison");
		assertEquals(2, pair.path("common").asInt());
		assertEquals(1, pair.path("rightOnly").asInt());
		assertEquals(0, pair.path("leftOnly").asInt());
		pairAccess("user-20", 0);
		assertEquals(3, api(path + "&action=comparePeople", input).at("/comparison/common").asInt());
		currentOrg = 50;
		var blocked = api(path + "&action=comparePeople", input).path("comparison");
		assertFalse(blocked.at("/left/range/enabled").asBoolean());
		assertFalse(blocked.at("/right/range/enabled").asBoolean());
		assertEquals(0, blocked.path("common").asInt());
	}

	@Test
	void pairRequiresDirectoryAndRevision() throws Exception {
		String id = vocabularySource();
		String path = "/policies?dataset=" + id + "&action=comparePeople";
		var input = new DatasetInspection.Pair("user-20", "user-25", 1, "");
		api(path, input, 403);
		listUsers = true;
		for (String bad : List.of("user-20", "user-21", "user-22", "user-26", "org-51", "user-" + uid, "")) {
			api(path, new DatasetInspection.Pair("user-20", bad, 1, ""), 422);
		}
		api(path, new DatasetInspection.Pair("user-20", "user-25", 2, ""), 409);
		pairAccess("user-20", 0);
		grantScope(id, scopeRule("user-20", true, List.of(), List.of(), List.of()), "");
		api(path, input, 409);
		var base = api("/policies?dataset=" + id, null).at("/state/revision").asString();
		var result = api(path, new DatasetInspection.Pair("user-25", "user-20", 1, base)).path("comparison");
		assertFalse(result.at("/left/range/enabled").asBoolean());
		assertEquals(3, result.path("rightOnly").asInt());
	}

	@Test
	void datasetInspectionUsesActualOrganizationAndHonorsDenials() throws Exception {
		String id = vocabularySource();
		String path = "/policies?dataset=" + id;
		String inspect = path + "&action=inspect";
		var input = new DatasetInspection.Input("user-20", 1, "");
		api(inspect, input, 403);
		listUsers = true;
		api(inspect, new DatasetInspection.Input("org-51", 1, ""), 422);
		api(inspect, new DatasetInspection.Input("user-20", 2, ""), 409);
		var denied = api(inspect, input).at("/report/before/decision");
		assertFalse(denied.path("enabled").asBoolean());
		assertEquals(0, denied.path("samples").size());
		db.put(0, "policy", "user-20", uid, new Policy("user-20", true, Access.REGIONS, Access.METRICS, true, 0));
		var none = List.<String> of();
		grantScope(id, scopeRule("org-51", true, List.of("上海"), none, none), "");
		api(inspect, input, 409);
		var state = api(path, null);
		var now = new DatasetInspection.Input("user-20", 1, state.at("/state/revision").asString());
		assertEquals(2, api(inspect, now).at("/report/before/decision/rows").asInt());
		currentOrg = 50;
		assertFalse(api(inspect, now).at("/report/before/decision/enabled").asBoolean());
		assertEquals(state, api(path, null));
	}

	@Test
	void datasetInspectionBindsPreviewToGlobalPolicy() throws Exception {
		String id = vocabularySource();
		listUsers = true;
		String path = "/policies?dataset=" + id + "&action=";
		var rule = scopeRule("user-20", true, List.of("上海"), List.of("库存金额"), List.of());
		db.put(0, "policy", "user-20", uid, new Policy("user-20", true, Access.REGIONS, Access.METRICS, true, 0));
		var form = new DatasetPolicies.Form(1, "", rule, "", "");
		var preview = api(path + "preview", form);
		assertFalse(preview.at("/impact/before/decision/enabled").asBoolean());
		assertEquals(2, preview.at("/impact/after/decision/rows").asInt());
		db.put(0, "policy", "user-20", uid, new Policy("user-20", true, Access.REGIONS, Access.METRICS, true, 2));
		api(path + "apply", new DatasetPolicies.Form(1, "", rule, "", preview.path("stamp").asString()), 409);
		var limited = api(path + "preview", form).at("/impact/after");
		assertEquals(2, limited.path("matched").asInt());
		assertTrue(limited.at("/decision/enabled").asBoolean());
		assertEquals(0, limited.at("/decision/rows").asInt());
	}

	@Test
	void memberPreviewIntersection() throws Exception {
		String id = vocabularySource();
		listUsers = true;
		String path = "/policies?dataset=" + id;
		db.put(0, "policy", "org-51", uid, new Policy("org-51", true, Access.REGIONS, Access.METRICS, true, 0));
		db.put(0, "policy", "user-27", uid, new Policy("user-27", true, Access.REGIONS, Access.METRICS, true, 2));
		grantScope(id, scopeRule("org-51", true, List.of("杭州"), List.of(), List.of()), "");
		grantScope(id, scopeRule("user-28", true, List.of("杭州"), List.of("库存金额"), List.of()), "");
		var state = api(path, null);
		String revision = state.at("/state/revision").asString();
		var rule = new DatasetScope.Rule("org-51", true, null, List.of(rowLimit("档位", "重点")), List.of(), List.of("仓库"));
		var members = List.of("user-20", "user-28", "user-27");
		var report = api(path + "&action=preview", new DatasetPolicies.Form(1, revision, rule, "", "", members));
		assertEquals(state, api(path, null));
		var people = report.path("members");
		assertEquals(3, people.size());
		assertFalse(people.toString().contains("samples"));
		assertEquals(1, people.at("/0/before/rows").asInt());
		assertEquals(1, people.at("/0/after/rows").asInt());
		assertEquals(1, people.at("/0/added").asInt());
		assertEquals(1, people.at("/0/removed").asInt());
		assertEquals("仓库", people.at("/0/after/masked/0").asString());
		assertEquals(0, people.at("/1/after/rows").asInt());
		assertEquals("库存金额", people.at("/1/after/hidden/0").asString());
		assertTrue(people.at("/1/after/enabled").asBoolean());
		assertEquals(0, people.at("/2/added").asInt());
		assertEquals(0, people.at("/2/removed").asInt());
		assertTrue(people.at("/2/after/reasons/0").asString().contains("最小样本"));
		var stamp = report.path("stamp").asString();
		api(path + "&action=apply", new DatasetPolicies.Form(1, revision, rule, "", stamp), 409);
		api(path + "&action=apply", new DatasetPolicies.Form(1, revision, rule, "", stamp, members));
		assertFalse(api(path, null).path("history").toString().contains("account20"));
	}

	@Test
	void memberPreviewGuards() throws Exception {
		String id = vocabularySource();
		String path = "/policies?dataset=" + id + "&action=";
		db.put(0, "policy", "org-51", uid, new Policy("org-51", true, Access.REGIONS, Access.METRICS, true, 0));
		var rule = scopeRule("org-51", true, List.of(), List.of(), List.of());
		var members = List.of("user-20");
		var form = new DatasetPolicies.Form(1, "", rule, "", "", members);
		api(path + "preview", form, 403);
		listUsers = true;
		for (var invalid : List.of(List.of("user-20", "user-20"), List.of("user-25"), List.of("user-21"), List.of("org-51"), List.of("user-2001"),
			List.of("user-20", "user-21", "user-22", "user-23", "user-24", "user-25"))) {
			api(path + "preview", new DatasetPolicies.Form(1, "", rule, "", "", invalid), 422);
		}
		var personal = scopeRule("user-20", true, List.of(), List.of(), List.of());
		api(path + "preview", new DatasetPolicies.Form(1, "", personal, "", "", members), 422);
		var stamp = api(path + "preview", form).path("stamp").asString();
		var signed = new DatasetPolicies.Form(1, "", rule, "", stamp, members);
		currentOrg = 50;
		api(path + "apply", signed, 422);
		currentOrg = 51;
		db.put(0, "policy", "user-20", uid, new Policy("user-20", false, Access.REGIONS, Access.METRICS, true, 0));
		api(path + "apply", signed, 409);
		var denied = api(path + "preview", form).at("/members/0/after");
		assertFalse(denied.path("enabled").asBoolean());
		assertEquals(0, denied.path("rows").asInt());
		assertTrue(denied.path("metrics").isEmpty());
	}

	@Test
	void subjectsVerifyMembershipAndProtectReassignment() throws Exception {
		String id = vocabularySource();
		String endpoint = "/policies?dataset=" + id + "&action=";
		String lookup = endpoint + "subjects";
		var search = Map.of("kind", "user", "keyword", "3");
		db.put(10, "policy", "user-33", uid, new Policy("user-33", true, Access.REGIONS, Access.METRICS, true, 0));
		var personal = api(lookup, search);
		assertFalse(personal.path("directory").asBoolean());
		assertEquals(1, personal.path("items").size());
		assertEquals("user-3", personal.at("/items/0/key").asString());
		api(lookup, Map.of("kind", "bad"), 422);
		listUsers = true;
		var found = api(lookup, Map.of("kind", "org", "keyword", "仓储"));
		assertEquals("org-51", found.at("/items/1/key").asString());
		assertEquals("org-51", api(lookup, search).at("/items/0/primary").asString());
		var none = List.<String> of();
		api(endpoint + "preview", new DatasetPolicies.Form(1, "", scopeRule("org-88", true, none, none, none), "", ""), 422);
		grantScope(id, scopeRule("org-51", true, List.of("上海"), none, none), "");
		String base = api("/policies?dataset=" + id, null).at("/state/revision").asString();
		var r = scopeRule("user-20", true, none, none, none);
		var preview = api(endpoint + "preview", new DatasetPolicies.Form(1, base, r, "", ""));
		assertTrue(preview.path("automatic").asBoolean());
		assertEquals("org-51", preview.path("combined").asString());
		assertEquals(2, preview.at("/decision/rows").asInt());
		api(endpoint + "preview", new DatasetPolicies.Form(1, base, r, "org-50", ""), 422);
		currentOrg = 50;
		api(endpoint + "apply", new DatasetPolicies.Form(1, base, r, "", preview.path("stamp").asString()), 409);
		assertEquals(3, grantScope(id, r, "").path("rows").asInt());
		listUsers = false;
		assertFalse(grantScope(id, scopeRule("user-20", false, none, none, none), "").path("enabled").asBoolean());
	}

	private GrantExpiry.Request batchTerm(String id, List<String> subjects, java.time.Instant until, String stamp) throws Exception {
		String base = api("/policies?dataset=" + id, null).at("/state/revision").asString();
		return new GrantExpiry.Request(1, base, subjects, until == null ? "disable" : "deadline", until, "项目交接", stamp);
	}

	private String applyTerm(String id, List<String> keys, java.time.Instant until) throws Exception {
		String url = "/policies?dataset=" + id + "&action=expiry";
		var trial = api(url + "Preview", batchTerm(id, keys, until, ""));
		var signed = batchTerm(id, keys, until, trial.path("stamp").asString());
		var rev = api(url + "Apply", signed).path("revision").asString();
		api(url + "Apply", signed, 409);
		return rev;
	}

	@Test
	void expiryFlow() throws Exception {
		String id = aliasSource();
		var personal = new DatasetScope.Rule("user-4", true, null, List.of(), List.of("库存金额"), List.of("仓库"),
			new DatasetScope.IndicatorScope(false, List.of()));
		grantScope(id, warehouseRows("org-13"), "");
		grantScope(id, personal, "");
		var keys = List.of("org-13", "user-4");
		var until = java.time.Instant.now().plusSeconds(3600);
		String path = "/policies?dataset=" + id;
		var trial = api(path + "&action=expiryPreview", batchTerm(id, keys, until, ""));
		assertEquals(2, trial.path("changed").asInt());
		assertEquals(2, trial.at("/entries/0/matched").asInt());
		assertEquals(3, trial.at("/entries/1/matched").asInt());
		assertEquals(2, api(path, null).path("history").size());
		var rev = applyTerm(id, keys, until);
		var work = api(path, null);
		assertEquals(4, work.path("history").size());
		for (int i = 0; i < 2; i++) {
			var log = work.path("history").get(i);
			assertEquals(rev, log.at("/batch/id").asString());
			assertEquals("项目交接", log.at("/batch/reason").asString());
			for (String key : List.of("rows", "alternatives", "indicatorScope", "hidden", "masked", "subject")) {
				assertEquals(log.path("before").path(key), log.path("after").path(key));
			}
		}
		uid = 4;
		String scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "", "", "", "", "", scope);
		assertEquals("13", api("/ask", Map.of("dataset", pick)).path("total").asString());
		uid = 2001;
		applyTerm(id, keys, null);
		uid = 4;
		assertEquals(0, api("/catalog", null).path("datasets").size());
		api("/ask", Map.of("dataset", pick), 403);
	}

	@Test
	void expiryInvalid() throws Exception {
		var id = aliasSource();
		grantScope(id, warehouseRows("user-3"), "");
		grantScope(id, scopeRule("user-4", false, List.of(), List.of(), List.of()), "");
		var url = "/policies?dataset=" + id;
		var before = api(url, null).path("state");
		for (var key : List.of("user-3", "user-4", "user-2001", "user-11", "org-13", "")) {
			api(url + "&action=expiryPreview", batchTerm(id, List.of("user-3", key), null, ""), 422);
		}
		var empty = new java.util.ArrayList<String>();
		empty.add("user-3");
		empty.add(null);
		api(url + "&action=expiryPreview", batchTerm(id, empty, null, ""), 422);
		api(url + "&action=expiryApply", batchTerm(id, List.of("user-3", "user-4"), null, ""), 422);
		assertEquals(before, api(url, null).path("state"));
		assertEquals(2, api(url, null).path("history").size());
	}

	@Test
	void expiryDirectory() throws Exception {
		var id = aliasSource();
		listUsers = true;
		grantScope(id, warehouseRows("user-20"), "");
		var keys = List.of("user-20");
		var url = "/policies?dataset=" + id + "&action=expiry";
		var date = java.time.Instant.now().plusSeconds(7200);
		String stamp = api(url + "Preview", batchTerm(id, keys, date, "")).path("stamp").asString();
		currentOrg = 50;
		api(url + "Apply", batchTerm(id, keys, date, stamp), 409);
		listUsers = false;
		api(url + "Preview", batchTerm(id, keys, date, ""), 422);
		applyTerm(id, keys, null);
	}

	@Test
	void expiryRestore() throws Exception {
		var id = aliasSource();
		var date = java.time.Instant.now().plusSeconds(3600);
		var a = new DatasetScope.Rule("user-3", true, java.time.Instant.EPOCH, List.of(), List.of(), List.of());
		var b = new DatasetScope.Rule("user-4", true, date, List.of(), List.of(), List.of());
		db.put(0, DatasetScope.KIND, id, uid, new DatasetScope.State(1, Store.id(), List.of(a, b)));
		var url = "/policies?dataset=" + id;
		var keys = List.of("user-3", "user-4");
		var trial = api(url + "&action=expiryPreview", batchTerm(id, keys, date, ""));
		assertTrue(trial.at("/entries/0/expired").asBoolean());
		assertEquals(1, trial.path("changed").asInt());
		applyTerm(id, keys, date);
		assertEquals(1, api(url, null).path("history").size());
		api(url + "&action=expiryPreview", batchTerm(id, keys, date, ""), 422);
		applyTerm(id, keys, date.minusSeconds(60));
		applyTerm(id, keys, date.plusSeconds(60));
		assertEquals(5, api(url, null).path("history").size());
	}

	@Test
	void expiryStale() throws Exception {
		var id = aliasSource();
		grantScope(id, warehouseRows("user-3"), "");
		var keys = List.of("user-3");
		var url = "/policies?dataset=" + id + "&action=expiry";
		var form = batchTerm(id, keys, null, "");
		var stamp = api(url + "Preview", form).path("stamp").asString();
		var data = batchTerm(id, keys, null, stamp);
		api(url + "Apply", form, 409);
		api(url + "Apply", new GrantExpiry.Request(1, data.base(), keys, "disable", null, "理由变化", stamp), 409);
		api(url + "Apply", batchTerm(id, keys, java.time.Instant.now().plusSeconds(500), stamp), 409);
		grantScope(id, warehouseRows("user-4"), "");
		api(url + "Apply", data, 409);
		api(url + "Apply", batchTerm(id, List.of("user-3", "user-4"), null, stamp), 409);
		uid = 4;
		api(url + "Preview", form, 403);
		api(url + "Apply", data, 403);
	}

	@Test
	void expiryLimits() throws Exception {
		var id = aliasSource();
		grantScope(id, warehouseRows("user-3"), "");
		var url = "/policies?dataset=" + id + "&action=expiryPreview";
		var keys = List.of("user-3");
		var base = batchTerm(id, keys, null, "").base();
		for (var reason : List.of(" ", "多\n行", "a".repeat(121))) {
			api(url, new GrantExpiry.Request(1, base, keys, "disable", null, reason, ""), 422);
		}
		api(url, batchTerm(id, List.of(), null, ""), 422);
		api(url, batchTerm(id, java.util.stream.IntStream.range(3, 24).mapToObj(i -> "user-" + i).toList(), null, ""), 422);
		api(url, batchTerm(id, keys, java.time.Instant.EPOCH, ""), 422);
		api(url, new GrantExpiry.Request(1, base, keys, "disable", java.time.Instant.now(), "交接", ""), 422);
		api(url, new GrantExpiry.Request(1, base, keys, "enable", null, "交接", ""), 422);
		api(url, new GrantExpiry.Request(2, base, keys, "disable", null, "交接", ""), 409);
	}

	private DatasetScope.Filter rowLimit(String name, String... values) {
		return new DatasetScope.Filter(name, List.of(values));
	}

	private DatasetScope.Rule pairedRows(String subject, List<DatasetScope.Filter> first, List<List<DatasetScope.Filter>> more) {
		return new DatasetScope.Rule(subject, true, null, first, List.of(), List.of(), null, more);
	}

	private DatasetScope.Rule warehouseRows(String subject) {
		return pairedRows(subject, List.of(rowLimit("仓库", "上海"), rowLimit("档位", "重点")), List.of(List.of(rowLimit("仓库", "杭州"), rowLimit("档位", "普通"))));
	}

	@Test
	void rowGroupsAccess() throws Exception {
		var id = aliasSource();
		var org = warehouseRows("org-13");
		assertEquals(2, grantScope(id, org, "").path("rows").asInt());
		uid = 4;
		String scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "", scope);
		var answer = api("/ask", Map.of("dataset", pick));
		assertEquals("77", answer.path("total").asString());
		assertEquals(2, answer.path("rows").asInt());
		assertEquals("13", dialogue(pick, "dialog", "库存量", null, 200).at("/answer/total").asString());
		uid = 2001;
		var user = pairedRows("user-4", List.of(rowLimit("仓库", "上海")), List.of(List.of(rowLimit("档位", "重点"))));
		assertEquals(1, grantScope(id, user, "org-13").path("rows").asInt());
		uid = 4;
		api("/ask", Map.of("dataset", pick), 409);
		var fresh = api("/catalog", null).at("/datasets/0/scope").asString();
		var next = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "", fresh);
		assertEquals("58", api("/ask", Map.of("dataset", next)).path("total").asString());
	}

	@Test
	void rowGroupsOverlap() throws Exception {
		var id = aliasSource();
		var rule = new DatasetScope.Rule("user-4", true, null, List.of(rowLimit("仓库", "上海")), List.of("库存金额"), List.of("档位"), null,
			List.of(List.of(rowLimit("档位", "普通"))));
		var preview = api("/policies?dataset=" + id + "&action=preview", new DatasetPolicies.Form(1, "", rule, "", ""));
		assertEquals(2, preview.at("/rowMatches/0/added").asInt());
		assertEquals(2, preview.at("/rowMatches/1/matched").asInt());
		assertEquals(1, preview.at("/rowMatches/1/added").asInt());
		assertEquals(3, grantScope(id, rule, "").path("rows").asInt());
		uid = 4;
		var entry = api("/catalog", null).at("/datasets/0");
		assertFalse(entry.toString().contains("库存金额"));
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "档位", "", "", "", "", entry.path("scope").asString());
		var answer = api("/ask", Map.of("dataset", pick));
		assertEquals("25", answer.path("total").asString());
		assertEquals("******", answer.at("/groups/0/label").asString());
	}

	@Test
	void rowGroupsLimits() throws Exception {
		String id = aliasSource();
		var first = List.of(rowLimit("仓库", "上海", "杭州"), rowLimit("档位", "普通"));
		var url = "/policies?dataset=" + id + "&action=preview";
		for (var bad : List.of(List.<DatasetScope.Filter> of(), List.of(rowLimit("档位", "普通"), rowLimit("仓库", "杭州", "上海")),
			List.of(rowLimit("档位", "普通"), rowLimit("档位", "重点")), List.of(rowLimit("仓库")), List.of(rowLimit("仓库", "上海", "上海")), List.of(rowLimit("仓库", "外部")),
			List.of(rowLimit("库存金额", "58")))) {
			api(url, new DatasetPolicies.Form(1, "", pairedRows("user-4", first, List.of(bad)), "", ""), 422);
		}
		api(url, new DatasetPolicies.Form(1, "", pairedRows("user-4", List.of(), List.of(first)), "", ""), 422);
		api(url, new DatasetPolicies.Form(1, "", pairedRows("user-4", first, java.util.Collections.nCopies(8, first)), "", ""), 422);
		var eight = java.util.stream.IntStream.range(1, 8).mapToObj(i -> List.of(rowLimit("仓库", "地点" + i))).toList();
		var opts = Map.of("仓库", java.util.stream.IntStream.range(0, 8).mapToObj(i -> "地点" + i).toList());
		RowGroups.validate(pairedRows("user-4", List.of(rowLimit("仓库", "地点0")), eight), opts);
		assertEquals(0, api("/policies?dataset=" + id, null).path("history").size());
	}

	@Test
	void rowGroupsChange() throws Exception {
		String id = aliasSource();
		var url = "/policies?dataset=" + id;
		var rule = warehouseRows("user-4");
		var response = api(url + "&action=preview", new DatasetPolicies.Form(1, "", rule, "", ""));
		var changed = pairedRows("user-4", rule.rows(), List.of(List.of(rowLimit("仓库", "上海"))));
		api(url + "&action=apply", new DatasetPolicies.Form(1, "", changed, "", response.path("stamp").asString()), 409);
		grantScope(id, rule, "");
		var state = api(url, null);
		var legacy = scopeRule("user-4", true, List.of(), List.of(), List.of());
		assertFalse(db.json.writeValueAsString(legacy).contains("alternatives"));
		api(url + "&action=preview", new DatasetPolicies.Form(1, state.at("/state/revision").asString(), legacy, "", ""), 422);
		assertEquals(1, grantScope(id, pairedRows("user-4", rule.rows(), List.of()), "").path("rows").asInt());
		assertEquals("杭州", api(url, null).at("/history/0/before/alternatives/0/0/values/0").asString());
	}

	@Test
	void rowGroupsInspection() throws Exception {
		String id = vocabularySource();
		listUsers = true;
		db.put(0, "policy", "user-20", uid, new Policy("user-20", true, Access.REGIONS, Access.METRICS, true, 2));
		grantScope(id, scopeRule("org-51", true, List.of("上海"), List.of(), List.of()), "");
		String url = "/policies?dataset=" + id;
		var revision = api(url, null).at("/state/revision").asString();
		var result = api(url + "&action=preview", new DatasetPolicies.Form(1, revision, warehouseRows("user-20"), "", ""));
		assertEquals(1, result.at("/impact/after/matched").asInt());
		assertEquals(0, result.at("/impact/after/decision/rows").asInt());
		assertEquals(0, result.at("/rowMatches/0/added").asInt());
		assertEquals(0, result.at("/rowMatches/1/matched").asInt());
	}

	@Test
	void rowGroupsDefinitions() {
		var groups = new RowGroups(warehouseRows("user-4"), List.of("仓库", "档位"));
		var c = new Definitions.Condition("仓库", "上海");
		var d = new Definitions.Condition("档位", "普通");
		assertFalse(groups.allows(List.of(c, d)));
		assertTrue(groups.allows(List.of(d)));
		assertFalse(groups.allows(new MetricFilter("and", List.of(c, d), List.of())));
		assertTrue(groups.allows(new MetricFilter("or", List.of(c, d), List.of())));
	}

	@Test
	void datasetPermissionsIntersectAndRevoke() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var money = approveMeasure(id, measureRule("money", "金额合计", "sum", "库存金额", "", "元"), "", "");
		var units = approveMeasure(id, measureRule("units", "数量合计", "sum", "库存量", "", "件"), "", "");
		var price = approveMeasure(id, measureRule("price", "综合单价", "divide", money, units, "元/件"), "", "");
		var org = scopeRule("org-13", true, List.of("上海"), List.of(), List.of("档位"));
		assertEquals(2, grantScope(id, org, "").path("rows").asInt());
		var user = scopeRule("user-4", true, List.of("上海", "杭州"), List.of("库存金额"), List.of());
		var preview = grantScope(id, user, "org-13");
		assertEquals(2, preview.path("rows").asInt());
		assertEquals("数量合计", preview.at("/metrics/0").asString());
		assertEquals(1, preview.path("metrics").size());
		assertEquals(1, preview.path("samples").size());
		assertEquals(2, api("/policies?dataset=" + id, null).path("history").size());
		uid = 4;
		api("/policies?dataset=" + id, null, 403);
		var entry = api("/catalog", null).at("/datasets/0");
		String scope = entry.path("scope").asString();
		assertFalse(scope.isBlank());
		assertFalse(entry.toString().contains("库存金额"));
		var defs = api("/definitions?dataset=" + id + "&scope=metrics", null);
		assertFalse(defs.has("history"));
		assertFalse(defs.toString().contains("综合单价"));
		assertFalse(api("/definitions?dataset=" + id, null).path("edit").asBoolean());
		var selection = new Datasets.Selection(id, 1, "库存量", "sum", "档位", "", "", "", price, scope);
		var answer = api("/ask", Map.of("dataset", selection));
		assertEquals("20", answer.path("total").asString());
		assertEquals("******", answer.at("/groups/0/label").asString());
		assertEquals(1, answer.path("groups").size());
		assertEquals("20.00", api("/ask", Map.of("dataset", selection, "text", "按档位统计数量合计")).path("total").asString());
		for (var text : List.of("按仓库统计库存金额", "按仓库统计综合单价", "金额合计")) {
			api("/ask", Map.of("dataset", selection, "text", text), 422);
		}
		api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "库存量", "sum", "", "档位", "重点", "", price, scope)), 422);
		api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "库存量", "sum", "", "", "", "", price)), 409);
		uid = 2001;
		var noRows = grantScope(id, scopeRule("user-4", true, List.of("杭州"), List.of(), List.of()), "org-13");
		assertEquals(0, noRows.path("rows").asInt());
		uid = 4;
		api("/ask", Map.of("dataset", selection), 409);
		uid = 2001;
		assertFalse(grantScope(id, scopeRule("user-4", false, List.of(), List.of(), List.of()), "org-13").path("enabled").asBoolean());
		uid = 4;
		api("/ask", Map.of("dataset", selection), 403);
		assertEquals(0, api("/catalog", null).path("datasets").size());
		api("/definitions?dataset=" + id, null, 403);
	}

	@Test
	void datasetPermissionsValidateAndProtectSmallSamples() throws Exception {
		String id = vocabularySource();
		var none = List.<String> of();
		String preview = "/policies?dataset=" + id + "&action=preview";
		for (var rule : List.of(scopeRule("user-2001", true, none, none, none), scopeRule("user-04", true, none, none, none),
			scopeRule("org-8", true, List.of("未知"), none, none), scopeRule("org-8", true, none, List.of("内部列"), none),
			scopeRule("org-8", true, none, none, List.of("库存量")), scopeRule("org-8", true, none, List.of("档位"), List.of("档位")),
			new DatasetScope.Rule("user-4", true, java.time.Instant.EPOCH, List.of(), none, none))) {
			api(preview, new DatasetPolicies.Form(1, "", rule, "", ""), 422);
		}
		var rule = scopeRule("user-5", true, none, List.of("档位"), none);
		api(preview, new DatasetPolicies.Form(1, "", rule, "org-99", ""), 422);
		api(preview, new DatasetPolicies.Form(1, "", rule, "", ""), 422);
		db.put(0, "policy", "user-5", uid, new Access.Policy("user-5", true, List.of("华东"), List.of("net"), false, 2));
		grantScope(id, rule, "");
		uid = 5;
		var entry = api("/catalog", null).at("/datasets/0");
		assertFalse(entry.toString().contains("档位"));
		String scope = entry.path("scope").asString();
		var selection = new Datasets.Selection(id, 1, "记录数", "count", "", "", "", "", "", scope);
		assertEquals("0", api("/ask", Map.of("dataset", selection)).path("total").asString());
		api("/ask", Map.of("dataset", selection, "text", "按档位统计记录数"), 422);
		api("/policies?dataset=" + id, null, 403);
		api("/sources", null, 403);
		db.put(0, "policy", "user-5", uid, new Access.Policy("user-5", true, List.of("华东"), List.of("net"), false, 0));
		api("/ask", Map.of("dataset", selection), 409);
		var refreshed = api("/catalog", null).at("/datasets/0/scope").asString();
		var query = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "", refreshed);
		assertEquals("25", api("/ask", Map.of("dataset", query)).path("total").asString());
		change = true;
		calls = 0;
		api("/ask", Map.of("dataset", query), 403);
	}

	private JsonNode dialogue(Datasets.Selection pick, String mode, String text, String parent, int status) throws Exception {
		var body = new java.util.HashMap<String, Object>();
		body.put("dataset", pick);
		body.put("mode", mode);
		body.put("text", text);
		body.put("parent", parent);
		return api("/ask", body, status);
	}

	private String nextTurn(Datasets.Selection pick, String question, String parent, String total) throws Exception {
		var result = dialogue(pick, "dialog", question, parent, 200);
		assertEquals(total, result.at("/answer/total").asString());
		return result.at("/turn/id").asString();
	}

	private Datasets.Selection boardPick(String id, String registry) {
		return new Datasets.Selection(id, 1, "", "", "", "", "", "", registry);
	}

	private String pinBoard(String id, String registry, String metric, String value) throws Exception {
		var pick = boardPick(id, registry);
		String turn = nextTurn(pick, "按仓库统计" + metric, null, value);
		var widget = new DatasetBoards.Input(turn, null, null, "库存统计", "bar", 8, "");
		return api("/boards?dataset=" + id, Map.of("dataset", pick, "title", "口径锁定", "shared", true, "widgets", List.of(widget))).path("id").asString();
	}

	@Test
	void datasetBoardPinned() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		String render = "/boards/render?dataset=" + id;
		String path = "/boards?dataset=" + id;
		String review = "/boards/review?dataset=" + id;
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String saved = pinBoard(id, first, "库存总额", "107.00");
		String pending = pinBoard(id, first, "库存总额", "107.00");
		var unrelated = approveMeasure(id, measureRule("units", "件数合计", "sum", "库存量", "", "件"), "", "");
		var same = boardPick(id, unrelated);
		assertEquals(0, api(render, Map.of("dataset", same, "id", saved)).path("changes").size());
		uid = 3;
		api(review, Map.of("dataset", same, "id", saved, "approve", true));
		uid = 2001;
		var latest = approveMeasure(id, measureRule("money", "单批峰值", "max", "库存金额", "", "元"), first, "");
		var reused = approveMeasure(id, measureRule("other", "库存总额", "min", "库存金额", "", "元"), "", "");
		var pick = boardPick(id, reused);
		var open = Map.of("dataset", pick, "id", saved);
		api(render, Map.of("dataset", same, "id", saved), 409);
		uid = 3;
		api(review, Map.of("dataset", pick, "id", pending, "approve", true), 409);
		api(review, Map.of("dataset", pick, "id", pending, "approve", false));
		uid = 4;
		var result = api(render, open);
		assertEquals(1, api(path, null).at("/0/locked").asInt());
		assertEquals("单批峰值", result.at("/changes/0/current").asString());
		assertEquals("107.00", result.at("/widgets/0/answer/total").asString());
		assertEquals("88.00", api(render, Map.of("dataset", pick, "id", saved, "filters", Map.of("仓库", "上海"))).at("/widgets/0/answer/total").asString());
		api(render, Map.of("dataset", pick, "id", saved, "resume", 0), 409);
		uid = 2001;
		var w = new DatasetBoards.Input(null, saved, 0, "统计", "bar", 8, "档位");
		api(render, Map.of("dataset", pick, "widgets", List.of(w)), 409);
		var edit = Map.of("dataset", pick, "title", "调整口径", "widgets", List.of(w), "base", saved, "upgrade", true);
		var preview = api(render, edit);
		assertEquals("58.00", preview.at("/widgets/0/answer/total").asString());
		assertEquals(latest, preview.at("/widgets/0/answer/calculation/plan/id").asString());
		assertEquals(2, api(path, edit).path("revision").asInt());
		api(path, edit, 409);
		db.remove(0, DatasetIndicators.HISTORY, id + ":1:" + first);
		api(render, open, 403);
	}

	private DatasetScope.Rule indicatorRule(String key, boolean all, String... codes) {
		return new DatasetScope.Rule(key, true, null, List.of(), List.of(), List.of(), new DatasetScope.IndicatorScope(all, List.of(codes)));
	}

	@Test
	void datasetIndicatorIntersection() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var money = approveMeasure(id, measureRule("money", "金额合计", "sum", "库存金额", "", "元"), "", "");
		var units = approveMeasure(id, measureRule("units", "数量合计", "sum", "库存量", "", "件"), "", "");
		var price = approveMeasure(id, measureRule("price", "综合单价", "divide", money, units, "元/件"), "", "");
		var policies = "/policies?dataset=" + id;
		assertTrue(api(policies, null).at("/indicators").toString().contains("\"dependencies\":[\"money\",\"units\"]"));
		grantScope(id, indicatorRule("org-13", false, "units", "price"), "");
		var d = grantScope(id, indicatorRule("user-4", false, "units", "price", "money"), "org-13");
		assertEquals("[\"数量合计\"]", d.path("metrics").toString());
		assertEquals("主组织未开放依赖项「金额合计」", d.at("/restrictions/0/reason").asString());
		assertEquals("主组织未开放此指标", d.at("/restrictions/1/reason").asString());
		uid = 4;
		var entry = api("/catalog", null).at("/datasets/0");
		assertEquals(1, entry.at("/indicators/items").size());
		var defs = api("/definitions?dataset=" + id + "&scope=metrics", null);
		assertFalse(defs.has("history"));
		assertFalse(defs.toString().contains("金额合计"));
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", price, entry.path("scope").asString());
		assertEquals("25.00", api("/ask", Map.of("dataset", pick, "text", "按仓库统计数量合计")).path("total").asString());
		api("/ask", Map.of("dataset", pick, "text", "按仓库统计综合单价"), 422);
		uid = 2001;
		assertEquals(0, grantScope(id, indicatorRule("user-4", false), "org-13").path("metrics").size());
		uid = 4;
		api("/ask", Map.of("dataset", pick), 409);
		assertEquals(0, api("/catalog", null).at("/datasets/0/indicators/items").size());
		uid = 2001;
		assertEquals(1, grantScope(id, indicatorRule("user-4", true), "org-13").path("metrics").size());
	}

	@Test
	void datasetIndicatorGuard() throws Exception {
		String id = vocabularySource();
		String endpoint = "/policies?dataset=" + id;
		String path = endpoint + "&action=preview";
		var old = scopeRule("user-4", true, List.of(), List.of(), List.of());
		assertFalse(db.json.writeValueAsString(old).contains("indicatorScope"));
		grantScope(id, indicatorRule("user-4", false), "");
		var base = api(endpoint, null).at("/state/revision").asString();
		var latest = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		for (var rule : List.of(old, indicatorRule("user-4", false, "unknown"), indicatorRule("user-4", false, "money", "money"),
			indicatorRule("user-4", true, "money"))) {
			api(path, new DatasetPolicies.Form(1, base, rule, "", ""), 422);
		}
		var next = indicatorRule("user-4", false, "money");
		var preview = api(path, new DatasetPolicies.Form(1, base, next, "", ""));
		approveMeasure(id, measureRule("money", "库存总额", "max", "库存金额", "", "元"), latest, "");
		api(endpoint + "&action=apply", new DatasetPolicies.Form(1, base, next, "", preview.path("stamp").asString()), 409);
		assertEquals(1, grantScope(id, next, "").path("metrics").size());
	}

	@Test
	void datasetIndicatorPinned() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String high = approveMeasure(id, measureRule("high", "重点金额", "filter", first, "", "元"), "", "");
		String saved = pinBoard(id, high, "重点金额", "58.00");
		uid = 3;
		api("/boards/review?dataset=" + id, Map.of("dataset", boardPick(id, high), "id", saved, "approve", true));
		uid = 2001;
		grantScope(id, indicatorRule("user-4", false, "high"), "");
		String latest = approveMeasure(id, measureRule("high", "批次金额", "max", "库存金额", "", "元"), high, "");
		uid = 4;
		var entry = api("/catalog", null).at("/datasets/0");
		assertEquals("批次金额", entry.at("/indicators/items/0/rule/name").asString());
		var pick = new Datasets.Selection(id, 1, "", "", "", "", "", "", latest, entry.path("scope").asString());
		assertEquals(0, api("/boards?dataset=" + id, null).size());
		api("/boards/render?dataset=" + id, Map.of("dataset", pick, "id", saved), 403);
	}

	@Test
	void datasetBoardPinnedScope() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String high = approveMeasure(id, measureRule("high", "重点金额", "filter", first, "", "元"), "", "");
		String saved = pinBoard(id, high, "重点金额", "58.00");
		uid = 3;
		api("/boards/review?dataset=" + id, Map.of("dataset", boardPick(id, high), "id", saved, "approve", true));
		uid = 2001;
		String latest = approveMeasure(id, measureRule("high", "批次金额", "max", "库存金额", "", "元"), high, "");
		grantScope(id, scopeRule("user-4", true, List.of(), List.of(), List.of("档位")), "");
		uid = 4;
		var scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var pick = new Datasets.Selection(id, 1, "", "", "", "", "", "", latest, scope);
		assertEquals(0, api("/boards?dataset=" + id, null).size());
		api("/boards/render?dataset=" + id, Map.of("dataset", pick, "id", saved), 403);
	}

	@Test
	void datasetBoardDisplay() throws Exception {
		String id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		String turn = nextTurn(pick, "按仓库统计库存金额", null, "107");
		String render = "/boards/render?dataset=" + id;
		String path = "/boards?dataset=" + id;
		var widget = new java.util.HashMap<String, Object>(Map.of("turn", turn, "title", "最低金额", "chart", "table", "width", 6));
		var draft = Map.of("dataset", pick, "title", "库存盘点", "shared", false, "widgets", List.of(widget));
		assertFalse(api(render, draft).at("/widgets/0").has("display"));
		widget.put("display", Map.of("order", "desc"));
		assertEquals("desc", api(render, draft).at("/widgets/0/display/order").asString());
		widget.put("display", Map.of("order", "asc", "limit", 1));
		String saved = api(path, draft).path("id").asString();
		var result = api(render, Map.of("dataset", pick, "id", saved)).at("/widgets/0");
		assertEquals("asc", result.at("/display/order").asString());
		assertEquals(1, result.at("/display/limit").asInt());
		var back = api(render, Map.of("dataset", pick, "id", saved, "resume", 0));
		assertEquals("asc", back.at("/intent/rank/order").asString());
		assertEquals(2, result.at("/answer/groups").size());
		assertEquals("107", result.at("/answer/total").asString());
		var copy = Map.of("board", saved, "index", 0, "title", "最高金额", "chart", "bar", "width", 8, "display", Map.of("order", "desc", "limit", 100));
		assertEquals(100, api(render, Map.of("dataset", pick, "widgets", List.of(copy))).at("/widgets/0/display/limit").asInt());
	}

	@Test
	void datasetBoardInvalidDisplay() throws Exception {
		String id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		String turn = nextTurn(pick, "按仓库统计库存金额", null, "107");
		String render = "/boards/render?dataset=" + id;
		var widget = new java.util.HashMap<String, Object>(Map.of("turn", turn, "title", "库存", "chart", "line", "width", 6));
		var draft = Map.of("dataset", pick, "title", "库存盘点", "shared", false, "widgets", List.of(widget));
		for (var limit : List.of(-1, 0, 101, 1.5)) {
			widget.put("display", Map.of("order", "asc", "limit", limit));
			api(render, draft, 422);
			api("/boards?dataset=" + id, draft, 422);
		}
		widget.put("display", Map.of("order", "unknown"));
		api(render, draft, 422);
		widget.put("display", Map.of("order", "desc"));
		widget.put("chart", "card");
		api(render, draft, 422);
	}

	private java.util.HashMap<String, Object> viewSetup() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		String step = nextTurn(pick, "按仓库统计库存金额", null, "107");
		var widget = new DatasetBoards.Input(step, null, null, "金额", "bar", 8, "档位");
		var draft = Map.of("dataset", pick, "title", "仓储", "shared", true, "widgets", List.of(widget));
		String suffix = "?dataset=" + id;
		var board = api("/boards" + suffix, draft).path("id").asString();
		var data = new java.util.HashMap<String, Object>(Map.of("dataset", pick, "id", board, "action", "list"));
		uid = 3;
		api("/boards/render" + suffix + "&views=true", data, 422);
		api("/boards/review" + suffix, Map.of("dataset", pick, "id", board, "approve", true));
		uid = 4;
		var shelf = api("/boards/render" + suffix + "&views=true", data);
		assertEquals(0, shelf.path("items").size());
		data.put("revision", shelf.path("revision").asString());
		data.put("mode", "mutual");
		data.put("path", List.of(new Definitions.Condition("仓库", "上海"), new Definitions.Condition("档位", "重点")));
		data.put("title", "上海重点");
		data.put("action", "create");
		data.put("pinned", true);
		return data;
	}

	private String viewsPath(Map<String, Object> data) {
		return "/boards/render?dataset=" + ((Datasets.Selection) data.get("dataset")).id() + "&views=true";
	}

	@Test
	void boardCompareDrill() throws Exception {
		var data = viewSetup();
		var pick = (Datasets.Selection) data.get("dataset");
		var path = "/boards/render?dataset=" + pick.id();
		var request = new java.util.HashMap<String, Object>(Map.of("dataset", pick, "id", data.get("id"), "filters", Map.of("仓库", "上海")));
		request.put("cascade", new BoardCascade.Input("path", List.of("仓库"), Map.of("仓库", List.of("杭州"))));
		var both = api(path, request);
		assertEquals("仓库", both.at("/widgets/0/answer/group").asString());
		assertEquals(2, both.at("/widgets/0/answer/groups").size());
		assertEquals("107", both.at("/widgets/0/answer/total").asString());
		request.put("resume", 0);
		var turn = api(path, request);
		assertEquals("杭州", turn.at("/intent/filters/0/also/0").asString());
		nextTurn(pick, "只看普通", turn.path("id").asString(), "49");
		request.remove("resume");
		request.put("cascade", new BoardCascade.Input("path", List.of("仓库")));
		var single = api(path, request);
		assertEquals("档位", single.at("/widgets/0/answer/group").asString());
		assertEquals("88", single.at("/widgets/0/answer/total").asString());
	}

	@Test
	void boardCompareMutual() throws Exception {
		var data = viewSetup();
		var pick = (Datasets.Selection) data.get("dataset");
		var path = "/boards/render?dataset=" + pick.id();
		var request = new java.util.HashMap<String, Object>(Map.of("dataset", pick, "id", data.get("id"), "filters", Map.of("仓库", "杭州", "档位", "重点")));
		var order = List.of("仓库", "档位");
		var extra = Map.of("仓库", List.of("上海"));
		request.put("cascade", new BoardCascade.Input("mutual", order, extra));
		var linked = api(path, request);
		assertEquals("58", linked.at("/widgets/0/answer/total").asString());
		assertEquals(1, linked.at("/controls/仓库").size());
		assertEquals("上海", linked.at("/controls/仓库/0").asString());
		request.put("cascade", new BoardCascade.Input("path", order, extra));
		assertEquals(2, api(path, request).at("/controls/仓库").size());
		request.put("cascade", new BoardCascade.Input("mutual", order, Map.of("仓库", List.of("上海"), "档位", List.of("普通"))));
		assertEquals("107", api(path, request).at("/widgets/0/answer/total").asString());
	}

	@Test
	void boardCompareViews() throws Exception {
		var data = viewSetup();
		String path = viewsPath(data);
		for (var bad : List.of(new DialogueFilter("仓库", "上海", List.of("上海"), false), new DialogueFilter("仓库", "上海", List.of("杭州"), true),
			new DialogueFilter("仓库", "上海", List.of("未知"), false))) {
			data.put("path", List.of(bad));
			api(path, data, 422);
		}
		data.put("path", List.of(new DialogueFilter("仓库", "上海", List.of("杭州"), false), new DialogueFilter("档位", "普通")));
		var shelf = api(path, data);
		data.put("action", "list");
		var restored = api(path, data);
		assertEquals(shelf, restored);
		assertEquals("杭州", restored.at("/items/0/path/0/also/0").asString());
		assertEquals("普通", restored.at("/items/0/path/1/value").asString());
	}

	@Test
	void boardCompareInvalid() throws Exception {
		var data = viewSetup();
		var pick = (Datasets.Selection) data.get("dataset");
		var path = "/boards/render?dataset=" + pick.id();
		for (var bad : List.of(Map.of("仓库", List.of("上海")), Map.of("档位", List.of("普通")), Map.of("仓库", List.of("未知")), Map.of("仓库", List.of(" ")),
			Map.of("仓库", List.of()), Map.of("仓库", java.util.Collections.nCopies(20, "杭州")))) {
			var cascade = Map.of("mode", "path", "order", List.of("仓库"), "also", bad);
			api(path, Map.of("dataset", pick, "id", data.get("id"), "filters", Map.of("仓库", "上海"), "cascade", cascade, "resume", 0), 422);
		}
		assertEquals(0, dialogue(pick, "history", "", null, 200).path("items").size());
	}

	@Test
	void boardComparePreset() throws Exception {
		var id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		var turn = nextTurn(pick, "按仓库统计库存量，排除杭州", null, "20");
		var w = new DatasetBoards.Input(turn, null, null, "库存", "bar", 8, "档位");
		var request = Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("仓库", "上海"), "cascade",
			new BoardCascade.Input("mutual", List.of("仓库"), Map.of("仓库", List.of("杭州"))));
		api("/boards/render?dataset=" + id, request, 422);
	}

	@Test
	void boardViewsFlow() throws Exception {
		var data = viewSetup();
		String path = viewsPath(data);
		var shelf = api(path, data);
		String key = shelf.path("pinned").asString();
		assertEquals(key, shelf.at("/items/0/key").asString());
		assertEquals("重点", shelf.at("/items/0/path/1/value").asString());
		assertEquals("mutual", shelf.at("/items/0/mode").asString());
		api(path, data, 409);
		data.put("revision", shelf.path("revision").asString());
		api(path, data, 422);
		data.put("key", key);
		data.put("action", "rename");
		data.put("title", "  重点仓  ");
		var renamed = api(path, data);
		assertEquals("重点仓", renamed.at("/items/0/title").asString());
		data.put("revision", renamed.path("revision").asString());
		data.put("action", "update");
		data.put("mode", "path");
		data.put("path", List.of(new Definitions.Condition("仓库", "杭州")));
		var updated = api(path, data);
		assertEquals("杭州", updated.at("/items/0/path/0/value").asString());
		assertEquals(key, updated.path("pinned").asString());
		data.put("revision", updated.path("revision").asString());
		data.put("action", "pin");
		data.put("pinned", false);
		var unpinned = api(path, data);
		assertTrue(unpinned.path("pinned").isNull());
		data.put("revision", unpinned.path("revision").asString());
		data.put("pinned", true);
		var pinned = api(path, data);
		data.put("revision", pinned.path("revision").asString());
		data.put("action", "delete");
		var empty = api(path, data);
		assertTrue(empty.path("pinned").isNull());
		assertEquals(0, empty.path("items").size());
	}

	@Test
	void boardViewsGuards() throws Exception {
		var data = viewSetup();
		String path = viewsPath(data);
		var valid = data.get("path");
		for (var filters : List.of(List.of(), List.of(new Definitions.Condition("仓库", "不存在")),
			List.of(new Definitions.Condition("仓库", "上海"), new Definitions.Condition("仓库", "杭州")),
			List.of(new Definitions.Condition("仓库", "杭州"), new Definitions.Condition("档位", "重点")))) {
			data.put("path", filters);
			api(path, data, 422);
		}
		data.put("path", valid);
		for (String title : List.of(" ", "x".repeat(31), "a\nb")) {
			data.put("title", title);
			api(path, data, 422);
		}
		for (int i = 0; i < 20; i++) {
			data.put("title", "区域" + i);
			var shelf = api(path, data);
			data.put("revision", shelf.path("revision").asString());
			assertEquals(i + 1, shelf.path("items").size());
		}
		data.put("title", "超限");
		api(path, data, 422);
	}

	@Test
	void boardViewsScope() throws Exception {
		var data = viewSetup();
		var pick = (Datasets.Selection) data.get("dataset");
		String path = viewsPath(data);
		var created = api(path, data);
		data.put("action", "list");
		assertEquals(created, api(path, data));
		uid = 2001;
		var own = api(path, data);
		assertEquals(0, own.path("items").size());
		data.put("action", "delete");
		data.put("revision", own.path("revision").asString());
		data.put("key", created.path("pinned").asString());
		api(path, data, 409);
		grantScope(pick.id(), scopeRule("user-4", true, List.of("杭州"), List.of(), List.of()), "");
		uid = 4;
		data.put("action", "list");
		api(path, data, 409);
		var restricted = new Datasets.Selection(pick.id(), 1, "", "", "", "", "", "", "", api("/catalog", null).at("/datasets/0/scope").asString());
		data.put("dataset", restricted);
		var limited = api(path, data);
		assertTrue(limited.path("reset").asBoolean());
		assertFalse(limited.toString().contains("上海"));
		data.put("action", "create");
		data.put("revision", limited.path("revision").asString());
		api(path, data, 422);
		uid = 2001;
		api("/boards?dataset=" + pick.id(), Map.of("dataset", pick, "withdraw", data.get("id")));
		uid = 4;
		data.put("action", "list");
		api(path, data, 403);
	}

	private Map<String, Object> renewalForm(String id, String question, String total) throws Exception {
		var pick = boardPick(id, "");
		var step = nextTurn(pick, question, null, total);
		var tile = new DatasetBoards.Input(step, null, null, "价值", "bar", 8, "档位", new DatasetBoards.Display("desc", java.math.BigDecimal.ONE));
		var key = api("/boards?dataset=" + id, Map.of("dataset", pick, "title", "原作品", "widgets", List.of(tile))).path("id").asString();
		transferVersion("?dataset=" + id, true);
		var input = new java.util.HashMap<String, Object>();
		input.put("id", key);
		input.put("dataset", new Datasets.Selection(id, 2, "", "", "", "", "", "", ""));
		input.put("mapping", Map.of("仓库", "库区", "档位", "档位", "库存金额", "库存金额"));
		input.put("values", Map.of());
		return input;
	}

	@Test
	void boardRenewalFlow() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		String path = "/boards?dataset=" + id;
		String render = "/boards/render?dataset=" + id;
		String save = path + "&renewal=save";
		var body = renewalForm(id, "按仓库统计库存金额，排除杭州", "88");
		assertTrue(api(path, null).at("/0/renewable").asBoolean());
		api(render, Map.of("id", body.get("id"), "dataset", body.get("dataset")), 403);
		var source = api(render + "&renewal=inspect", body);
		assertEquals("88", source.at("/before/0/answer/total").asString());
		assertEquals(3, source.path("columns").size());
		body.put("shared", true);
		var preview = api(render + "&renewal=preview", body);
		assertEquals("库区", preview.at("/after/0/answer/group").asString());
		assertTrue(preview.at("/after/0/intent/filters/0/exclude").asBoolean());
		assertEquals(1, preview.at("/after/0/display/limit").asInt());
		assertEquals("档位", preview.at("/after/0/drill").asString());
		api(save, body, 409);
		body.put("stamp", preview.path("stamp").asString());
		body.put("shared", false);
		api(save, body, 409);
		body.put("shared", true);
		uid = 3;
		api(render + "&renewal=inspect", body, 403);
		api(save, body, 403);
		uid = 2001;
		var result = api(save, body);
		assertEquals(2, result.path("revision").asInt());
		assertEquals("待复核", result.path("state").asString());
		api(save, body, 409);
		assertEquals(2, api(path, null).size());
		var decision = Map.of("id", result.path("id").asString(), "dataset", body.get("dataset"), "approve", true);
		api("/boards/review?dataset=" + id, decision, 403);
		uid = 4;
		noBoardReview = true;
		assertEquals(0, api(path, null).size());
		noBoardReview = false;
		uid = 3;
		api("/boards/review?dataset=" + id, decision);
		uid = 4;
		assertEquals("88", api(render, decision).at("/widgets/0/answer/total").asString());
	}

	@Test
	void boardRenewalBarriers() throws Exception {
		var id = vocabularySource();
		var body = renewalForm(id, "按仓库统计库存金额", "107");
		String path = "/boards/render?dataset=" + id + "&renewal=";
		api(path + "unknown", body, 422);
		var preview = api(path + "preview", body);
		body.put("stamp", preview.path("stamp").asString());
		transferVersion("?dataset=" + id, false);
		transferVersion("?dataset=" + id, true);
		api(path + "inspect", body, 409);
		body.put("dataset", new Datasets.Selection(id, 4, "", "", "", "", "", "", ""));
		api(path + "inspect", body, 409);
		api("/boards?dataset=" + id + "&renewal=save", body, 409);
	}

	@Test
	void boardRenewalValueGuards() throws Exception {
		var id = vocabularySource();
		var body = renewalForm(id, "按仓库统计库存金额，只看上海、杭州", "107");
		String path = "/boards/render?dataset=" + id + "&renewal=preview";
		var mapping = body.get("mapping");
		for (var fields : List.of(Map.of(), Map.of("仓库", "档位", "档位", "档位", "库存金额", "库存金额"), Map.of("仓库", "库存量", "档位", "档位", "库存金额", "库存金额"))) {
			body.put("mapping", fields);
			api(path, body, 422);
		}
		body.put("mapping", mapping);
		body.put("values", Map.of("仓库", Map.of("上海", "杭州")));
		api(path, body, 422);
		body.put("values", Map.of());
		body.put("mapping", Map.of("仓库", "档位", "档位", "库区", "库存金额", "库存金额"));
		api(path, body, 422);
		body.put("values", Map.of("仓库", Map.of("上海", "普通", "杭州", "普通")));
		api(path, body, 422);
		body.put("values", Map.of("仓库", Map.of("上海", "普通", "杭州", "重点")));
		var result = api(path, body);
		assertEquals("重点", result.at("/after/0/intent/filters/0/also/0").asString());
		body.put("stamp", result.path("stamp").asString());
		assertEquals("私有", api("/boards?dataset=" + id + "&renewal=save", body).path("state").asString());
	}

	@Test
	void boardRenewalIndicator() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var first = approveMeasure(id, measureRule("units", "库存件数", "sum", "库存量", "", "件"), "", "");
		String key = pinBoard(id, first, "库存件数", "25.00");
		String path = "/boards/render?dataset=" + id + "&renewal=";
		transferVersion("?dataset=" + id, true);
		var pick = new Datasets.Selection(id, 2, "", "", "", "", "", "", "");
		var input = Map.of("dataset", pick, "id", key, "mapping", Map.of("仓库", "库区"), "values", Map.of());
		api(path + "inspect", input, 409);
		api("/boards?dataset=" + id, Map.of("dataset", pick, "withdraw", key));
		assertEquals("25.00", api(path + "inspect", input).at("/before/0/answer/total").asString());
		api(path + "preview", input, 422);
		var rule = new IndicatorMath.Rule("units", "峰值件数", "运营", "峰值", "库存组", "max", "库存量", "", null, List.of("库区", "档位"), "件", 2);
		String url = "?scope=metrics&dataset=" + id;
		var trial = api("/definitions/preview" + url, new DatasetIndicators.Form(2, "", "", "", rule, "库区", ""));
		var tid = api("/definitions" + url, new DatasetIndicators.Form(2, "", "", "", rule, "库区", trial.path("stamp").asString())).path("id").asString();
		uid = 3;
		api("/definitions/review" + url, new DatasetIndicators.Decision("units", tid, 2, true, ""));
		uid = 2001;
		var next = new Datasets.Selection(id, 2, "", "", "", "", "", "", tid);
		var report = api(path + "preview", Map.of("dataset", next, "id", key, "mapping", Map.of("仓库", "库区"), "values", Map.of()));
		assertEquals("12.00", report.at("/after/0/answer/total").asString());
		assertEquals("峰值件数", report.at("/after/0/intent/query/measure").asString());
	}

	private Datasets.Selection drillSource() throws Exception {
		String src = source();
		var fields = new java.util.ArrayList<DatasetModel.Field>();
		fields.add(new DatasetModel.Field(false, "qty", "库存量", "number", "sum", src));
		for (var field : List.of("大区", "城市", "仓库", "档位", "品类", "渠道")) {
			fields.add(new DatasetModel.Field(false, field, field, "text", "sum", src));
		}
		var spec = new DatasetModel.Spec(null, 0, "仓配下钻", new DatasetModel.Relation(src, 1, "tenant", false, ""), null, true, fields, List.of(), List.of());
		var data = new java.util.HashMap<String, Object>();
		data.put("spec", spec);
		data.put("files", Map.of(src, "tenant,qty,大区,城市,仓库,档位,品类,渠道\n0,12,华东,上海,甲仓,普通,文具,门店\n0,8,华东,上海,甲仓,重点,茶,线上\n0,5,华东,杭州,乙仓,普通,文具,线上"));
		var digest = api("/datasets/validate", Map.of("dataset", data)).path("digest").asString();
		data.putAll(Map.of("rows", 3, "total", "25", "digest", digest));
		String id = api("/datasets/publish", Map.of("dataset", data, "rollback", false)).path("id").asString();
		return boardPick(id, "");
	}

	private DatasetBoards.Input chain(String turn, String... levels) {
		return new DatasetBoards.Input(turn, null, null, "分区库存", "table", 12, "城市", null, List.of(levels));
	}

	@Test
	void drillFlow() throws Exception {
		var p = drillSource();
		var turn = nextTurn(p, "按大区统计库存量", null, "25");
		var w = chain(turn, "仓库", "档位", "品类");
		String id = api("/boards?dataset=" + p.id(), Map.of("dataset", p, "widgets", List.of(w), "title", "仓配")).path("id").asString();
		String url = "/boards/render?dataset=" + p.id();
		var filters = new java.util.LinkedHashMap<String, String>();
		var fields = List.of("大区", "城市", "仓库", "档位", "品类");
		for (int i = 0; i < fields.size(); i++) {
			var r = api(url, Map.of("dataset", p, "id", id, "filters", filters, "cascade", new BoardCascade.Input("path", List.copyOf(filters.keySet()))));
			assertEquals(fields.get(i), r.at("/widgets/0/answer/group").asString());
			assertEquals(List.of("25", "25", "20", "20", "8").get(i), r.at("/widgets/0/answer/total").asString());
			if (i < 4) {
				filters.put(fields.get(i), List.of("华东", "上海", "甲仓", "重点").get(i));
			}
		}
		var resumed = api(url, Map.of("dataset", p, "id", id, "filters", filters, "resume", 0));
		assertEquals("品类", resumed.at("/intent/query/group").asString());
		assertEquals(4, resumed.at("/intent/filters").size());
		nextTurn(p, "改为平均", resumed.path("id").asString(), "8");
	}

	@Test
	void drillBounds() throws Exception {
		var p = drillSource();
		var t = nextTurn(p, "按大区统计库存量", null, "25");
		for (var bad : List.of(chain(t, "城市"), chain(t, "仓库", "仓库"), chain(t, "大区"), chain(t, "库存量"), chain(t, " "), chain(t, "无效"),
			chain(t, "仓库", "档位", "品类", "渠道"), new DatasetBoards.Input(t, null, null, "错误", "card", 4, "城市", null, List.of("仓库")),
			new DatasetBoards.Input(t, null, null, "错误", "bar", 4, "", null, List.of("仓库")))) {
			api("/boards/render?dataset=" + p.id(), Map.of("dataset", p, "widgets", List.of(bad)), 422);
		}
		var fixed = nextTurn(p, "只看线上", t, "13");
		api("/boards?dataset=" + p.id(), Map.of("dataset", p, "widgets", List.of(chain(fixed, "仓库", "档位", "品类")), "title", "预设冲突"), 422);
	}

	@Test
	void drillCross() throws Exception {
		var p = drillSource();
		var t = nextTurn(p, "按大区和渠道统计库存量", null, "25");
		var url = "/boards/render?dataset=" + p.id();
		api(url, Map.of("dataset", p, "widgets", List.of(chain(t, "渠道"))), 422);
		var r = api(url, Map.of("dataset", p, "widgets", List.of(chain(t, "仓库")), "filters", Map.of("城市", "上海", "大区", "华东")));
		assertEquals("仓库", r.at("/widgets/0/answer/group").asString());
		assertEquals("渠道", r.at("/widgets/0/answer/cross/field").asString());
		assertEquals(2, r.at("/widgets/0/answer/cross/columns").size());
	}

	@Test
	void drillMulti() throws Exception {
		var p = drillSource();
		var t = nextTurn(p, "按大区统计库存量", null, "25");
		var widgets = List.of(chain(t, "仓库", "档位"));
		var url = "/boards/render?dataset=" + p.id();
		var skipped = api(url, Map.of("dataset", p, "widgets", widgets, "filters", Map.of("城市", "上海")));
		assertEquals("大区", skipped.at("/widgets/0/answer/group").asString());
		var multi = new BoardCascade.Input("mutual", List.of("城市", "大区"), Map.of("城市", List.of("杭州")));
		var r = api(url, Map.of("dataset", p, "widgets", widgets, "filters", Map.of("城市", "上海", "大区", "华东"), "cascade", multi));
		assertEquals("城市", r.at("/widgets/0/answer/group").asString());
		assertEquals("25", r.at("/widgets/0/answer/total").asString());
	}

	@Test
	void drillScope() throws Exception {
		var p = drillSource();
		db.put(0, "policy", "user-4", uid, new Policy("user-4", true, Access.REGIONS, Access.METRICS, true, 0));
		grantScope(p.id(), scopeRule("user-4", true, List.of(), List.of("档位"), List.of()), "");
		uid = 4;
		var scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var reader = new Datasets.Selection(p.id(), 1, "库存量", "sum", "大区", "", "", "", "", scope);
		var t = nextTurn(reader, "按大区统计库存量", null, "25");
		api("/boards/render?dataset=" + p.id(), Map.of("dataset", reader, "widgets", List.of(chain(t, "仓库", "档位"))), 422);
	}

	@Test
	void datasetBoardFlow() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		String money = nextTurn(pick, "按仓库统计库存金额", null, "107");
		String qty = nextTurn(pick, "库存量", null, "25");
		var w1 = new DatasetBoards.Input(money, null, null, "金额", "bar", 8, "档位");
		var w2 = new DatasetBoards.Input(qty, null, null, "件数", "card", 4, "");
		var draft = Map.of("dataset", pick, "title", "库存盘点", "shared", true, "widgets", List.of(w1, w2));
		String suffix = "?dataset=" + id;
		String path = "/boards" + suffix;
		String render = "/boards/render" + suffix;
		String review = "/boards/review" + suffix;
		assertEquals("107", api(render, draft).at("/widgets/0/answer/total").asString());
		api(path, Map.of("dataset", pick, "title", "无组件", "widgets", List.of()), 422);
		api(path, Map.of("dataset", pick, "title", "超限", "widgets", java.util.Collections.nCopies(9, w1)), 422);
		api(path, Map.of("dataset", pick, "title", "跨来源", "widgets", List.of(Map.of("turn", qty, "board", "x", "width", 4, "chart", "card"))), 422);
		var saved = api(path, draft).path("id").asString();
		var open = Map.of("dataset", pick, "id", saved);
		var accept = Map.of("dataset", pick, "id", saved, "approve", true);
		api(review, accept, 403);
		uid = 3;
		api(path, draft, 409);
		assertTrue(api(path, null).at("/0/reviewable").asBoolean());
		api(review, accept);
		api(review, accept, 409);
		uid = 2001;
		var copy = new DatasetBoards.Input(null, saved, 0, "单项", "line", 12, "");
		var edit = Map.of("dataset", pick, "title", "库存新版", "base", saved, "widgets", List.of(copy));
		dialogue(pick, "forget", "", null, 200);
		assertEquals(2, api(path, edit).path("revision").asInt());
		api(path, edit, 409);
		uid = 4;
		assertEquals(1, api(path, null).size());
		api(path, edit, 403);
		assertEquals("107", api(render, open).at("/widgets/0/answer/total").asString());
		var east = api(render, Map.of("dataset", pick, "id", saved, "filters", Map.of("仓库", "上海")));
		assertEquals("档位", east.at("/widgets/0/answer/group").asString());
		assertEquals("88", east.at("/widgets/0/answer/total").asString());
		assertEquals("20", east.at("/widgets/1/answer/total").asString());
		assertEquals("已共享", east.path("state").asString());
		assertEquals("档位", east.at("/widgets/1/detail/group").asString());
		assertEquals("8", east.at("/widgets/1/detail/groups/1/value").asString());
		var turn = api(render, Map.of("dataset", pick, "id", saved, "filters", Map.of("仓库", "上海", "档位", "重点"), "resume", 1));
		assertEquals("8", dialogue(pick, "resume", "", turn.path("id").asString(), 200).at("/answer/total").asString());
		api(render, Map.of("dataset", pick, "id", saved, "filters", Map.of("仓库", "不存在")), 422);
		uid = 2001;
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of(), List.of()), "");
		uid = 4;
		api(render, open, 409);
		var restricted = new Datasets.Selection(id, 1, "", "", "", "", "", "", "", api("/catalog", null).at("/datasets/0/scope").asString());
		var view = api(render, Map.of("dataset", restricted, "id", saved));
		assertEquals("88", view.at("/widgets/0/answer/total").asString());
		assertFalse(view.toString().contains("杭州"));
		uid = 2001;
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of("库存金额"), List.of()), "");
		uid = 4;
		assertEquals(0, api(path, null).size());
		var hidden = new Datasets.Selection(id, 1, "", "", "", "", "", "", "", api("/catalog", null).at("/datasets/0/scope").asString());
		api(render, Map.of("dataset", hidden, "id", saved), 403);
		uid = 2001;
		api(path, Map.of("dataset", pick, "withdraw", saved));
		uid = 3;
		api(render, open, 403);
	}

	@Test
	void datasetBoardCascadeMatchesPathAndMutualFilters() throws Exception {
		String id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		var turn = nextTurn(pick, "按仓库统计库存量", null, "25");
		var w = new DatasetBoards.Input(turn, null, null, "库存", "bar", 8, "档位");
		var draft = Map.of("dataset", pick, "title", "仓库分布", "widgets", List.of(w));
		var saved = api("/boards?dataset=" + id, draft).path("id").asString();
		var endpoint = "/boards/render?dataset=" + id;
		var data = new java.util.HashMap<String, Object>();
		data.put("dataset", pick);
		data.put("id", saved);
		var order = List.of("仓库", "档位");
		data.put("filters", Map.of("档位", "重点", "仓库", "上海"));
		data.put("cascade", new BoardCascade.Input("path", order));
		var path = api(endpoint, data);
		assertEquals(2, path.at("/controls/仓库").size());
		assertEquals("仓库", path.at("/guides/档位/parents/0").asString());
		assertEquals("8", path.at("/widgets/0/answer/total").asString());
		data.put("cascade", new BoardCascade.Input("mutual", order));
		var mutual = api(endpoint, data);
		assertEquals(1, mutual.at("/controls/仓库").size());
		assertEquals("上海", mutual.at("/controls/仓库/0").asString());
		assertEquals("档位", mutual.at("/guides/仓库/parents/0").asString());
		data.put("filters", Map.of("档位", "重点", "仓库", "杭州"));
		data.put("resume", 0);
		api(endpoint, data, 422);
		assertEquals(1, dialogue(pick, "history", "", null, 200).path("items").size());
		data.remove("resume");
		data.put("filters", Map.of("档位", "普通", "仓库", "杭州"));
		for (var bad : List.of(new BoardCascade.Input("path", List.of("仓库", "仓库")), new BoardCascade.Input("other", order),
			new BoardCascade.Input("path", List.of("档位")), new BoardCascade.Input("mutual", List.of("档位", "不存在")))) {
			data.put("cascade", bad);
			api(endpoint, data, 422);
		}
		data.remove("cascade");
		assertEquals(2, api(endpoint, data).at("/controls/档位").size());
	}

	@Test
	void datasetBoardCascadeIntersectsPresetScopes() throws Exception {
		String id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		var east = nextTurn(pick, "上海的库存金额", null, "88");
		var west = nextTurn(pick, "杭州的库存量", null, "5");
		var w1 = new DatasetBoards.Input(east, null, null, "上海金额", "card", 6, "");
		var w2 = new DatasetBoards.Input(west, null, null, "杭州件数", "card", 6, "");
		var endpoint = "/boards/render?dataset=" + id;
		var output = api(endpoint, Map.of("dataset", pick, "widgets", List.of(w1, w2), "cascade", new BoardCascade.Input("path", List.of())));
		assertEquals(0, output.at("/controls/仓库").size());
		assertEquals(1, output.at("/controls/档位").size());
		assertEquals("普通", output.at("/controls/档位/0").asString());
		assertEquals("杭州件数", output.at("/guides/档位/restricted/0").asString());
		assertEquals(2, output.at("/guides/仓库/restricted").size());
		assertEquals("88", output.at("/widgets/0/answer/total").asString());
		assertEquals("5", output.at("/widgets/1/answer/total").asString());
		api(endpoint,
			Map.of("dataset", pick, "widgets", List.of(w1, w2), "cascade", new BoardCascade.Input("mutual", List.of("档位")), "filters", Map.of("档位", "重点")),
			422);
	}

	@Test
	void datasetBoardConditions() throws Exception {
		String id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		String source = nextTurn(pick, "上海的库存量", null, "20");
		String render = "/boards/render?dataset=" + id;
		var w = new DatasetBoards.Input(source, null, null, "存货", "card", 4, "");
		api(render, Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("仓库", "杭州")), 422);
		api(render, Map.of("dataset", pick, "widgets", List.of(new DatasetBoards.Input(source, null, null, "存货", "bar", 4, ""))), 422);
		api(render, Map.of("dataset", pick, "widgets", List.of(w), "resume", 0), 422);
		var output = api(render, Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("档位", "普通")));
		assertEquals("12", output.at("/widgets/0/answer/total").asString());
	}

	private Datasets.Selection dated(String role) throws Exception {
		String src = source();
		var fields = List.of(new DatasetModel.Field(false, "qty", "库存量", "number", "sum", src),
			new DatasetModel.Field(false, "depot", "仓库", "text", "sum", src), new DatasetModel.Field(false, "arrived", "入库日", role, "sum", src));
		var spec = new DatasetModel.Spec(null, 0, "库存日期", new DatasetModel.Relation(src, 1, "tenant", false, ""), null, true, fields, List.of(), List.of());
		var data = new java.util.HashMap<String, Object>();
		data.put("spec", spec);
		data.put("files", Map.of(src, "tenant,qty,depot,arrived\n0,12,上海,2026-11-22\n0,8,上海,2026-12-04\n0,5,杭州,2026-12-11"));
		var digest = api("/datasets/validate", Map.of("dataset", data)).path("digest").asString();
		data.putAll(Map.of("rows", 3, "total", "25", "digest", digest));
		String id = api("/datasets/publish", Map.of("dataset", data, "rollback", false)).path("id").asString();
		return new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
	}

	@Test
	void dateFlow() throws Exception {
		var pick = dated("day");
		var all = nextTurn(pick, "按仓库统计库存量，只看入库日=2026-11-01至2026-12-10", null, "20");
		var dec = nextTurn(pick, "只看2026年12月", all, "13");
		nextTurn(pick, "只看上海", dec, "8");
		nextTurn(pick, "去掉入库日筛选", dec, "25");
		nextTurn(pick, "2026年12月的库存量", null, "13");
		nextTurn(pick, "2026年11月呢", dec, "12");
		var saved = dialogue(pick, "resume", "", dec, 200);
		assertEquals("2026-12-01", saved.at("/turn/intent/filters/0/value").asString());
		assertEquals("2026-12-31", saved.at("/turn/intent/filters/0/through").asString());
		assertEquals(0, dialogue(pick, "dialog", "只看2024年2月", dec, 200).at("/answer/rows").asInt());
		assertEquals("2024-02-29", DialogueDates.parse("入库日", "day", "2024年2月").through());
		assertFalse(DialogueDates.parse("入库日", "day", "2024年2月").accepts(null));
	}

	@Test
	void dateMonths() throws Exception {
		var pick = dated("month");
		var first = nextTurn(pick, "库存量，只看2026年12月至2027年1月", null, "13");
		nextTurn(pick, "只看2026-11至2026-12", first, "25");
		dialogue(pick, "dialog", "只看2026-11-01至2026-12-12", first, 422);
		var page = api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", Map.of("field", "入库日")));
		assertEquals("month", page.at("/calendar/role").asString());
		assertEquals("2026-12", page.at("/calendar/latest").asString());
	}

	@Test
	void dateChoices() throws Exception {
		var pick = dated("day");
		var period = new DialogueFilter("入库日", "2026-11-22", null, false, "2026-12-04");
		var input = new DialogueChoices.Input(List.of(period, new DialogueFilter("仓库", "上海")), "入库日", "12", 1);
		var page = api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", input));
		assertEquals("2026-11-22", page.at("/calendar/earliest").asString());
		assertEquals("2026-12-04", page.at("/calendar/latest").asString());
		assertEquals(1, page.path("total").asInt());
		assertEquals(2, page.path("matched").asInt());
		assertEquals(0, dialogue(pick, "history", "", null, 200).path("items").size());
		var result = api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", input));
		assertEquals("20", result.at("/answer/total").asString());
		nextTurn(pick, "改为平均", result.at("/turn/id").asString(), "10");
	}

	@Test
	void dateGuards() throws Exception {
		var pick = dated("day");
		for (var text : List.of("只看2026年2月29日", "只看2026-12至2026-11", "排除2026年12月", "只看仓库=2026年12月", "只看2026年13月")) {
			dialogue(pick, "dialog", "库存量，" + text, null, 422);
		}
		String from = "2026-11-22";
		for (var f : List.of(new DialogueFilter("仓库", from, null, false, from), new DialogueFilter("入库日", from, null, true, from),
			new DialogueFilter("入库日", from, List.of("2026-12-04"), false, from), new DialogueFilter("入库日", from, null, false, "2026-12"),
			new DialogueFilter("入库日", from, null, false, "2026-11-21"), new DialogueFilter("入库日", from, null, false, "2026-11-31"))) {
			api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", Map.of("filters", List.of(f))), 422);
		}
		assertEquals(0, dialogue(pick, "history", "", null, 200).path("items").size());
	}

	private Map<String, Object> periodBoard(Datasets.Selection pick, String question, String total) throws Exception {
		var source = nextTurn(pick, "按入库日统计库存量" + question, null, total);
		var w = new DatasetBoards.Input(source, null, null, "各日库存", "bar", 6, "仓库");
		var saved = api("/boards?dataset=" + pick.id(), Map.of("dataset", pick, "title", "日期盘点", "widgets", List.of(w), "shared", false));
		return new java.util.HashMap<>(Map.of("dataset", pick, "id", saved.path("id").asString()));
	}

	private BoardCascade.Input period(String end) {
		return new BoardCascade.Input("path", List.of("入库日"), null, Map.of("入库日", end));
	}

	@Test
	void boardPeriodFlow() throws Exception {
		var pick = dated("day");
		String path = "/boards/render?dataset=" + pick.id();
		var request = periodBoard(pick, "", "25");
		request.put("filters", Map.of("入库日", "2026-12-01"));
		request.put("cascade", period("2026-12-31"));
		var dec = api(path, request);
		assertEquals("day", dec.at("/guides/入库日/temporal").asString());
		assertTrue(dec.at("/guides/仓库/temporal").isNull() || dec.at("/guides/仓库/temporal").isMissingNode());
		assertEquals("13", dec.at("/widgets/0/answer/total").asString());
		assertEquals("入库日", dec.at("/widgets/0/answer/group").asString());
		assertEquals(2, dec.at("/widgets/0/answer/groups").size());
		request.put("filters", Map.of("入库日", "2026-12-01", "仓库", "上海"));
		request.put("cascade", new BoardCascade.Input("mutual", List.of("入库日", "仓库"), null, Map.of("入库日", "2026-12-31")));
		var linked = api(path, request);
		assertEquals("8", linked.at("/widgets/0/answer/total").asString());
		assertEquals(2, linked.at("/controls/入库日").size());
		request.put("resume", 0);
		var resumed = api(path, request);
		assertEquals("2026-12-31", resumed.at("/intent/filters/0/through").asString());
		nextTurn(pick, "去掉仓库筛选", resumed.path("id").asString(), "13");
		request.remove("resume");
		request.put("filters", Map.of("入库日", "2026-12-04"));
		request.put("cascade", period("2026-12-04"));
		assertEquals("入库日", api(path, request).at("/widgets/0/answer/group").asString());
		request.put("cascade", new BoardCascade.Input("path", List.of("入库日")));
		assertEquals("仓库", api(path, request).at("/widgets/0/answer/group").asString());
	}

	@Test
	void boardPeriodPresets() throws Exception {
		var pick = dated("day");
		String path = "/boards/render?dataset=" + pick.id();
		var request = periodBoard(pick, "，只看2026年12月", "13");
		request.put("filters", Map.of("入库日", "2026-11-01"));
		request.put("cascade", period("2026-12-10"));
		var narrowed = api(path, request);
		assertEquals("8", narrowed.at("/widgets/0/answer/total").asString());
		assertEquals("2026-12-01", narrowed.at("/widgets/0/intent/filters/0/value").asString());
		assertEquals("2026-12-10", narrowed.at("/widgets/0/intent/filters/0/through").asString());
		request.put("cascade", period("2026-11-30"));
		api(path, request, 422);
		var span = new DialogueFilter("入库日", "2026-11-01", null, false, "2026-12-10");
		var explicit = new DialogueFilter("入库日", "2026-11-22", List.of("2026-12-11"), false);
		assertEquals(new DialogueFilter("入库日", "2026-11-22"), BoardPeriod.intersect("盘点", span, explicit, null));
		assertEquals(new DialogueFilter("入库日", "2026-12-04"), BoardPeriod.intersect("盘点", span, null, new Definitions.Condition("入库日", "2026-12-04")));
		var excluded = periodBoard(pick, "，排除入库日=2026-11-22", "13");
		excluded.put("filters", Map.of("入库日", "2026-11-01"));
		excluded.put("cascade", period("2026-12-31"));
		api(path, excluded, 422);
	}

	@Test
	void boardPeriodViews() throws Exception {
		var pick = dated("day");
		var request = periodBoard(pick, "", "25");
		var path = viewsPath(request);
		request.put("action", "list");
		var rev = api(path, request).path("revision").asString();
		request.putAll(Map.of("title", "十二月", "mode", "path", "action", "create", "revision", rev, "pinned", true));
		for (var bad : List.of(new DialogueFilter("入库日", "2026-12-01", null, true, "2026-12-31"),
			new DialogueFilter("仓库", "2026-12-01", null, false, "2026-12-31"), new DialogueFilter("入库日", "2026-12-01", null, false, "2026-12-03"))) {
			request.put("path", List.of(bad));
			api(path, request, 422);
		}
		request.put("path", List.of(new DialogueFilter("入库日", "2026-12-01", null, false, "2026-12-31")));
		var saved = api(path, request);
		assertEquals(saved.path("pinned").asString(), saved.at("/items/0/key").asString());
		request.put("action", "list");
		assertEquals("2026-12-31", api(path, request).at("/items/0/path/0/through").asString());
	}

	@Test
	void boardPeriodGuards() throws Exception {
		var pick = dated("day");
		String path = "/boards/render?dataset=" + pick.id();
		var request = periodBoard(pick, "", "25");
		request.put("filters", Map.of("入库日", "2026-12-01"));
		for (var bad : List.of(period("2026-12-03"), period("2026-12-32"), period("2026-12"), period("2026-11-30"),
			new BoardCascade.Input("path", List.of("入库日"), Map.of("入库日", List.of("2026-12-04")), Map.of("入库日", "2026-12-31")),
			new BoardCascade.Input("path", List.of("入库日"), null, Map.of("仓库", "2026-12-31")))) {
			request.put("cascade", bad);
			api(path, request, 422);
		}
		request.put("filters", Map.of("仓库", "2026-12-01"));
		request.put("cascade", new BoardCascade.Input("path", List.of("仓库"), null, Map.of("仓库", "2026-12-31")));
		api(path, request, 422);
	}

	@Test
	void boardPeriodMonth() throws Exception {
		var pick = dated("month");
		String path = "/boards/render?dataset=" + pick.id();
		var request = periodBoard(pick, "", "25");
		request.put("filters", Map.of("入库日", "2026-12"));
		request.put("cascade", period("2027-01"));
		var out = api(path, request);
		assertEquals("month", out.at("/guides/入库日/temporal").asString());
		assertEquals("13", out.at("/widgets/0/answer/total").asString());
		request.put("cascade", period("2027-01-01"));
		api(path, request, 422);
	}

	@Test
	void dateBoard() throws Exception {
		var pick = dated("day");
		var source = nextTurn(pick, "按仓库统计库存量，只看2026年12月", null, "13");
		var w = new DatasetBoards.Input(source, null, null, "十二月库存", "bar", 6, "");
		var path = "/boards/render?dataset=" + pick.id();
		var board = api(path, Map.of("dataset", pick, "widgets", List.of(w), "cascade", new BoardCascade.Input("mutual", List.of())));
		assertEquals(2, board.at("/controls/入库日").size());
		assertEquals("13", board.at("/widgets/0/answer/total").asString());
		api(path, Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("入库日", "2026-11-22")), 422);
		var filtered = api(path, Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("入库日", "2026-12-04")));
		assertEquals("8", filtered.at("/widgets/0/answer/total").asString());
	}

	@Test
	void multiValueFollowUp() throws Exception {
		var pick = new Datasets.Selection(vocabularySource(), 1, "库存金额", "sum", "仓库", "", "", "", "");
		var all = nextTurn(pick, "按仓库统计库存金额，只看上海、杭州", null, "107");
		var common = nextTurn(pick, "排除档位=重点", all, "49");
		nextTurn(pick, "改为平均", common, "24.5");
		nextTurn(pick, "只看杭州", common, "19");
		nextTurn(pick, "去掉档位筛选", common, "107");
		var east = nextTurn(pick, "排除杭州", all, "88");
		var answer = dialogue(pick, "resume", "", common, 200);
		assertEquals("杭州", answer.at("/turn/intent/filters/0/also/0").asString());
		assertTrue(answer.at("/turn/intent/filters/1/exclude").asBoolean());
		var avg = new Datasets.Selection(pick.id(), 1, "库存金额", "avg", "", "", "", "", "");
		assertEquals("44", dialogue(avg, "reframePreview", "", east, 200).at("/answer/total").asString());
		assertEquals(0, dialogue(pick, "dialog", "排除上海、杭州", east, 200).at("/answer/rows").asInt());
	}

	@Test
	void multiValueChoices() throws Exception {
		var pick = new Datasets.Selection(vocabularySource(), 1, "库存金额", "sum", "仓库", "", "", "", "");
		var warehouses = new DialogueFilter("仓库", "上海", List.of("杭州"), false);
		var tier = new DialogueFilter("档位", "普通", null, true);
		var byTier = new DialogueChoices.Input(List.of(warehouses, tier), "档位", "", 1);
		var page = api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", byTier));
		assertEquals(1, page.path("matched").asInt());
		assertEquals(2, page.path("total").asInt());
		var byWarehouse = new DialogueChoices.Input(List.of(warehouses, tier), "仓库", "", 1);
		var one = api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", byWarehouse));
		assertEquals(1, one.path("total").asInt());
		assertEquals("上海", one.at("/items/0/value").asString());
		assertEquals(0, dialogue(pick, "history", "", null, 200).path("items").size());
		var applied = api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", byWarehouse));
		assertEquals("58", applied.at("/answer/total").asString());
		nextTurn(pick, "只看档位=普通", applied.at("/turn/id").asString(), "49");
	}

	@Test
	void multiValueGuards() throws Exception {
		var pick = new Datasets.Selection(vocabularySource(), 1, "库存金额", "sum", "仓库", "", "", "", "");
		for (var bad : List.of(List.of("上海"), List.of("杭州", "杭州"), List.of(" "), List.of("未知"), java.util.Collections.nCopies(20, "杭州"))) {
			var input = new DialogueChoices.Input(List.of(new DialogueFilter("仓库", "上海", bad, true)), "仓库", "", 1);
			api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", input), 422);
		}
		for (var text : List.of("排除上海、普通", "只看上海、上海", "只看仓库=上海、", "排除仓库=未知", "排除上海，只看杭州")) {
			dialogue(pick, "dialog", "库存金额，" + text, null, 422);
		}
		assertEquals(0, dialogue(pick, "history", "", null, 200).path("items").size());
	}

	@Test
	void multiValueBoard() throws Exception {
		var id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "");
		var source = nextTurn(pick, "按仓库统计库存金额，只看仓库=上海、杭州，排除重点", null, "49");
		var w = new DatasetBoards.Input(source, null, null, "普通金额", "bar", 6, "");
		var path = "/boards/render?dataset=" + id;
		var board = api(path, Map.of("dataset", pick, "widgets", List.of(w), "cascade", new BoardCascade.Input("mutual", List.of())));
		assertEquals(2, board.at("/controls/仓库").size());
		assertEquals("普通", board.at("/controls/档位/0").asString());
		assertEquals(1, board.at("/controls/档位").size());
		api(path, Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("档位", "重点")), 422);
		var filtered = api(path, Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("仓库", "杭州")));
		assertEquals("19", filtered.at("/widgets/0/answer/total").asString());
	}

	@Test
	void datasetChoicesFollowCurrentFiltersWithoutWritingHistory() throws Exception {
		var pick = new Datasets.Selection(vocabularySource(), 1, "库存量", "sum", "仓库", "", "", "", "");
		var parent = nextTurn(pick, "上海的库存金额", null, "88");
		var base = Map.of("dataset", pick, "mode", "choices", "parent", parent, "criteria", Map.of("field", "仓库"));
		var report = api("/ask", base);
		assertEquals(2, report.path("matched").asInt());
		assertEquals(2, report.path("items").size());
		assertEquals("上海", report.at("/intent/filters/0/value").asString());
		var first = new Definitions.Condition("仓库", "上海");
		var second = new Definitions.Condition("档位", "重点");
		var filters = List.of(first, second);
		var input = new DialogueChoices.Input(filters.stream().map(c -> new DialogueFilter(c.field(), c.value())).toList(), "仓库", "上", 1);
		var narrowed = api("/ask", Map.of("dataset", pick, "mode", "choices", "parent", parent, "criteria", input));
		assertEquals(1, narrowed.path("total").asInt());
		assertEquals(1, narrowed.at("/items/0/rows").asInt());
		assertEquals(1, dialogue(pick, "history", "", null, 200).path("items").size());
		var applied = api("/ask", Map.of("dataset", pick, "mode", "refine", "parent", parent, "criteria", input));
		assertEquals(parent, applied.at("/turn/parent").asString());
		assertEquals("58", applied.at("/answer/total").asString());
		nextTurn(pick, "改看库存量", applied.at("/turn/id").asString(), "8");
		assertEquals("88", dialogue(pick, "resume", "", parent, 200).at("/answer/total").asString());
		var cleared = api("/ask", Map.of("dataset", pick, "mode", "refine", "parent", parent, "criteria", Map.of("filters", List.of())));
		assertEquals("107", cleared.at("/answer/total").asString());
		uid = 4;
		api("/ask", base, 409);
	}

	@Test
	void datasetChoicesSearchPagesKeepExactValues() throws Exception {
		String src = source();
		var fields = List.of(new DatasetModel.Field(false, "qty", "库存量", "number", "sum", src),
			new DatasetModel.Field(false, "shop", "门店", "text", "sum", src));
		var spec = new DatasetModel.Spec(null, 0, "门店库存", new DatasetModel.Relation(src, 1, "tenant", false, ""), null, true, fields, List.of(), List.of());
		var data = new java.util.HashMap<String, Object>();
		var csv = new StringBuilder("tenant,qty,shop\n0,7,\"A组,南=1\"");
		for (int i = 0; i < 20; i++) {
			csv.append("\n0,1,分店").append(i);
		}
		data.put("spec", spec);
		data.put("files", Map.of(src, csv.toString()));
		var digest = api("/datasets/validate", Map.of("dataset", data)).path("digest").asString();
		data.putAll(Map.of("rows", 21, "total", "27", "digest", digest));
		String id = api("/datasets/publish", Map.of("dataset", data, "rollback", false)).path("id").asString();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "门店", "", "", "", "");
		var first = api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", Map.of()));
		assertEquals(20, first.path("items").size());
		assertTrue(first.path("more").asBoolean());
		var last = api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", Map.of("page", 2)));
		assertEquals(1, last.path("items").size());
		assertFalse(last.path("more").asBoolean());
		var search = api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", Map.of("keyword", "a组")));
		assertEquals("A组,南=1", search.at("/items/0/value").asString());
		var criterion = new Definitions.Condition("门店", "A组,南=1");
		var applied = api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", Map.of("filters", List.of(criterion))));
		assertEquals("7", applied.at("/answer/total").asString());
		var second = last.at("/items/0/value").asString();
		var included = new DialogueFilter("门店", "A组,南=1", List.of(second), false);
		var multi = api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", Map.of("filters", List.of(included))));
		assertEquals("8", multi.at("/answer/total").asString());
		var except = new DialogueFilter("门店", "A组,南=1", List.of(second), true);
		var rest = api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", Map.of("filters", List.of(except))));
		assertEquals("19", rest.at("/answer/total").asString());
	}

	@Test
	void datasetChoicesRejectInvalidAndMaskedDimensions() throws Exception {
		var id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		var unknown = new Definitions.Condition("仓库", "未知");
		var first = new Definitions.Condition("仓库", "上海");
		for (var bad : List.of(Map.of("filters", List.of(first, first)), Map.of("filters", List.of(unknown)), Map.of("page", 0),
			Map.of("filters", List.of(first, first, first, first, first)), Map.of("field", "库存量"), Map.of("keyword", "甲".repeat(121)))) {
			api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", bad), 422);
		}
		api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", Map.of()), 422);
		api("/ask", Map.of("dataset", pick, "mode", "dialog", "criteria", Map.of()), 422);
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of("库存金额"), List.of("仓库")), "");
		uid = 4;
		String scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var restricted = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "", scope);
		var options = api("/ask", Map.of("dataset", restricted, "mode", "choices", "criteria", Map.of()));
		assertEquals(1, options.path("fields").size());
		assertEquals("档位", options.path("field").asString());
		assertEquals(2, options.path("matched").asInt());
		assertFalse(options.toString().contains("上海"));
		api("/ask", Map.of("dataset", restricted, "mode", "choices", "criteria", Map.of("field", "仓库")), 422);
		api("/ask", Map.of("dataset", restricted, "mode", "refine", "criteria", Map.of("filters", List.of(first))), 422);
		api("/ask", Map.of("dataset", pick, "mode", "choices", "criteria", Map.of()), 409);
	}

	private JsonNode reframe(Datasets.Selection pick, String id, String stamp, int status) throws Exception {
		return api("/ask", Map.of("dataset", pick, "mode", "reframe", "parent", id, "previewStamp", stamp), status);
	}

	private JsonNode runStar(Datasets.Selection pick, JsonNode item, int status) throws Exception {
		return api("/ask", Map.of("dataset", pick, "mode", "starRun", "parent", item.path("id").asString(), "previewStamp", item.path("proof").asString()),
			status);
	}

	@Test
	void questionStarsFlow() throws Exception {
		var pick = boardPick(vocabularySource(), "");
		var from = nextTurn(pick, "按仓库统计库存金额", null, "107");
		var step = nextTurn(pick, "只看上海、杭州，排除普通，前1名", from, "58");
		assertFalse(dialogue(pick, "star", "", step, 200).path("existing").asBoolean());
		assertTrue(dialogue(pick, "star", "", step, 200).path("existing").asBoolean());
		dialogue(pick, "forget", "", null, 200);
		dialogue(pick, "star", "", step, 409);
		var items = dialogue(pick, "stars", "", null, 200).path("items");
		assertEquals(1, items.size());
		var row = items.get(0);
		assertFalse(row.has("answer"));
		assertFalse(row.path("review").asBoolean());
		var fresh = runStar(pick, row, 200);
		assertEquals("58", fresh.at("/answer/total").asString());
		assertEquals(1, fresh.at("/turn/intent/rank/limit").asInt());
		assertTrue(fresh.at("/turn/parent").isNull());
		nextTurn(pick, "改看库存量", fresh.at("/turn/id").asString(), "8");
		dialogue(pick, "unstar", "", row.path("id").asString(), 200);
		runStar(pick, row, 409);
		assertEquals(2, dialogue(pick, "history", "", null, 200).path("items").size());
	}

	@Test
	void questionStarsIsolation() throws Exception {
		var pick = boardPick(vocabularySource(), "");
		var step = nextTurn(pick, "上海的库存金额", null, "88");
		dialogue(pick, "star", "变更", step, 422);
		dialogue(pick, "star", "", null, 422);
		dialogue(pick, "stars", "", step, 422);
		var key = dialogue(pick, "star", "", step, 200).path("id").asString();
		var row = dialogue(pick, "stars", "", null, 200).at("/items/0");
		dialogue(pick, "starRun", "", key, 409);
		runStar(boardPick(vocabularySource(), ""), row, 409);
		uid = 4;
		assertEquals(0, dialogue(pick, "stars", "", null, 200).path("items").size());
		dialogue(pick, "star", "", step, 409);
		dialogue(pick, "unstar", "", key, 409);
		runStar(pick, row, 409);
	}

	@Test
	void questionStarsMetric() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var version = approveMeasure(id, measureRule("units", "在库件数", "sum", "库存量", "", "件"), "", "");
		uid = 4;
		var pick = boardPick(id, version);
		var step = nextTurn(pick, "按仓库统计在库件数", null, "25.00");
		var key = dialogue(pick, "star", "", step, 200).path("id").asString();
		var item = dialogue(pick, "stars", "", null, 200).at("/items/0");
		assertEquals("25.00", runStar(pick, item, 200).at("/answer/total").asString());
		uid = 2001;
		grantScope(id, indicatorRule("user-4", false), "");
		uid = 4;
		var scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var now = new Datasets.Selection(id, 1, "", "", "", "", "", "", version, scope);
		var blocked = dialogue(now, "stars", "", null, 200).at("/items/0");
		assertFalse(blocked.toString().contains("在库件数"));
		assertTrue(blocked.path("intent").isNull());
		runStar(now, item, 409);
		dialogue(now, "unstar", "", key, 200);
	}

	@Test
	void questionStarsLimit() throws Exception {
		var pick = boardPick(vocabularySource(), "");
		String step = null;
		for (int i = 1; i <= 31; i++) {
			step = nextTurn(pick, "按仓库统计库存金额，前" + i + "名", null, "107");
			dialogue(pick, "star", "", step, i == 31 ? 422 : 200);
		}
		var items = dialogue(pick, "stars", "", null, 200).path("items");
		assertEquals(30, items.size());
		dialogue(pick, "unstar", "", items.get(0).path("id").asString(), 200);
		dialogue(pick, "star", "", step, 200);
	}

	@Test
	void dialogueReframeFlow() throws Exception {
		String id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "");
		var parent = nextTurn(pick, "上海的库存金额", null, "88");
		var avg = new Datasets.Selection(id, 1, "库存金额", "avg", "档位", "", "", "", "");
		var preview = dialogue(avg, "reframePreview", "", parent, 200);
		assertEquals("44", preview.at("/answer/total").asString());
		assertEquals(2, preview.at("/answer/groups").size());
		assertEquals(1, dialogue(pick, "history", "", null, 200).path("items").size());
		var stamp = preview.path("stamp").asString();
		reframe(new Datasets.Selection(id, 1, "库存量", "avg", "档位", "", "", "", ""), parent, stamp, 409);
		var result = reframe(avg, parent, stamp, 200);
		assertEquals(parent, result.at("/turn/parent").asString());
		assertEquals("上海", result.at("/turn/intent/filters/0/value").asString());
		assertEquals(preview.path("answer"), result.path("answer"));
		String child = result.at("/turn/id").asString();
		nextTurn(pick, "只看重点", child, "58");
		assertEquals("88", dialogue(pick, "resume", "", parent, 200).at("/answer/total").asString());
		var count = new Datasets.Selection(id, 1, "记录数", "count", "", "", "", "", "");
		assertEquals("2", dialogue(count, "reframePreview", "", child, 200).at("/answer/total").asString());
	}

	@Test
	void dialogueReframeGuards() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "");
		var avg = new Datasets.Selection(id, 1, "库存金额", "avg", "仓库", "", "", "", "");
		var parent = nextTurn(pick, "按仓库统计库存金额", null, "107");
		dialogue(avg, "reframePreview", "", null, 422);
		dialogue(avg, "reframePreview", "只看上海", parent, 422);
		dialogue(avg, "reframe", "", parent, 409);
		for (var invalid : List.of(pick, new Datasets.Selection(id, 1, "记录数", "sum", "", "", "", "", ""),
			new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "档位", "普通", "", ""), new Datasets.Selection(id, 1, "库存金额", "sum", "库存量", "", "", "", ""),
			new Datasets.Selection(id, 1, "库存金额", "metric", "", "", "", "", ""))) {
			dialogue(invalid, "reframePreview", "", parent, 422);
		}
		api("/ask", Map.of("dataset", avg, "mode", "reframePreview", "parent", parent, "criteria", Map.of()), 422);
		var stamp = dialogue(avg, "reframePreview", "", parent, 200).path("stamp").asString();
		var other = nextTurn(pick, "按仓库统计库存金额", null, "107");
		reframe(avg, other, stamp, 409);
		uid = 4;
		dialogue(avg, "reframePreview", "", parent, 409);
		uid = 2001;
		dialogue(pick, "forget", "", null, 200);
		reframe(avg, parent, stamp, 409);
	}

	@Test
	void dialogueReframeMetrics() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var version = approveMeasure(id, measureRule("units", "在库件数", "sum", "库存量", "", "件"), "", "");
		uid = 4;
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", version);
		var parent = nextTurn(pick, "上海的库存金额", null, "88");
		var metric = new Datasets.Selection(id, 1, "在库件数", "metric", "", "", "", "", version);
		var preview = dialogue(metric, "reframePreview", "", parent, 200);
		assertEquals("20.00", preview.at("/answer/total").asString());
		dialogue(new Datasets.Selection(id, 1, "在库件数", "avg", "", "", "", "", version), "reframePreview", "", parent, 422);
		uid = 2001;
		grantScope(id, indicatorRule("user-4", false), "");
		uid = 4;
		reframe(metric, parent, preview.path("stamp").asString(), 409);
		var scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var fresh = nextTurn(new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", version, scope), "库存金额", null, "107");
		dialogue(new Datasets.Selection(id, 1, "在库件数", "metric", "", "", "", "", version, scope), "reframePreview", "", fresh, 422);
	}

	@Test
	void datasetBasisCounts() throws Exception {
		var id = vocabularySource("0,30,上海,普通,0\n0,58,上海,重点,8\n0,19,杭州,普通,");
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "");
		var first = nextTurn(pick, "平均库存量", null, "4");
		var result = dialogue(pick, "basis", "", first, 200);
		assertEquals(3, result.path("rows").asInt());
		assertEquals(2, result.path("valid").asInt());
		assertEquals("8", result.path("sum").asString());
		assertTrue(result.path("prior").isNull());
		var zero = nextTurn(pick, "只看上海，只看普通", first, "0");
		var proof = dialogue(pick, "basis", "", zero, 200);
		assertEquals("0", proof.path("total").asString());
		assertEquals(1, proof.path("valid").asInt());
		assertEquals("库存量", proof.at("/prior/query/measure").asString());
		var empty = dialogue(pick, "dialog", "只看杭州", first, 200).at("/turn/id").asString();
		var missing = dialogue(pick, "basis", "", empty, 200);
		assertEquals(0, missing.path("valid").asInt());
		assertTrue(missing.path("total").isNull());
		assertEquals(1, missing.path("rows").asInt());
		var count = nextTurn(pick, "记录数", null, "3");
		assertTrue(dialogue(pick, "basis", "", count, 200).path("valid").isNull());
		assertEquals(4, dialogue(pick, "history", "", null, 200).path("items").size());
		dialogue(pick, "basis", "只看上海", first, 422);
		dialogue(pick, "basis", "", null, 422);
	}

	@Test
	void datasetBasisMetrics() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var avg = approveMeasure(id, measureRule("avgprice", "平均货值", "avg", "库存金额", "", "元"), "", "");
		var filtered = approveMeasure(id, measureRule("high", "重点均额", "filter", avg, "", "元"), "", "");
		var pick = boardPick(id, filtered);
		var step = nextTurn(pick, "重点均额", null, "58.00");
		var report = dialogue(pick, "basis", "", step, 200);
		assertEquals("avg", report.path("operation").asString());
		assertEquals(1, report.path("valid").asInt());
		assertEquals("58", report.path("sum").asString());
		approveMeasure(id, measureRule("units", "在库件数", "sum", "库存量", "", "件"), "", "");
		dialogue(pick, "basis", "", step, 409);
		api("/feedback", Map.of("parent", step, "dataset", id, "reason", "筛选有误"), 409);
	}

	@Test
	void datasetBasisFeedback() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "");
		var step = nextTurn(pick, "上海的库存金额", null, "88");
		var data = Map.of("parent", step, "dataset", id, "reason", "口径有误");
		api("/feedback", Map.of("parent", step, "dataset", id, "reason", "自定义反馈"), 422);
		uid = 4;
		dialogue(pick, "basis", "", step, 409);
		api("/feedback", data, 409);
		uid = 2001;
		var task = (java.util.concurrent.Callable<JsonNode>) () -> api("/feedback", data);
		var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
		try {
			var pair = workers.invokeAll(List.of(task, task));
			assertEquals(pair.get(0).get(), pair.get(1).get());
		} finally {
			workers.shutdownNow();
		}
		var receipt = api("/feedback", data);
		assertEquals(receipt, dialogue(pick, "basis", "", step, 200).path("receipt"));
		api("/feedback", Map.of("parent", step, "dataset", id, "reason", "结果有误"), 409);
		var saved = db.all(0, "datasetFeedback", DatasetBasis.Entry.class);
		assertEquals(1, saved.size());
		assertFalse(saved.toString().contains("上海"));
		var child = nextTurn(pick, "改为平均", step, "44");
		assertTrue(dialogue(pick, "basis", "", child, 200).path("receipt").isNull());
		dialogue(pick, "forget", "", null, 200);
		api("/feedback", data, 409);
		dialogue(pick, "basis", "", step, 409);
	}

	@Test
	void datasetBasisPermission() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", "");
		uid = 4;
		noFeedback = true;
		var step = nextTurn(pick, "库存金额", null, "107");
		var data = Map.of("parent", step, "dataset", id, "reason", "符合预期");
		api("/feedback", data, 403);
		assertTrue(dialogue(pick, "basis", "", step, 200).path("receipt").isNull());
		noFeedback = false;
		var next = nextTurn(pick, "库存金额", null, "107");
		var submission = Map.of("parent", next, "dataset", id, "reason", "符合预期");
		change = true;
		calls = 0;
		api("/feedback", submission, 403);
		change = false;
		assertTrue(db.all(0, "datasetFeedback", DatasetBasis.Entry.class).isEmpty());
		uid = 2001;
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of(), List.of()), "");
		uid = 4;
		dialogue(pick, "basis", "", next, 409);
		api("/feedback", submission, 409);
	}

	@Test
	void dialogueRankFlow() throws Exception {
		var pick = new Datasets.Selection(vocabularySource(), 1, "库存量", "sum", "仓库", "", "", "", "");
		var top = dialogue(pick, "dialog", "库存金额最高的三个仓库", null, 200);
		assertEquals("107", top.at("/answer/total").asString());
		assertEquals(2, top.at("/answer/groups").size());
		assertEquals("desc", top.at("/turn/intent/rank/order").asString());
		assertEquals(3, top.at("/turn/intent/rank/limit").asInt());
		String parent = top.at("/turn/id").asString();
		var low = nextTurn(pick, "改看后1名", parent, "107");
		var qty = nextTurn(pick, "改看库存量", low, "25");
		var input = new DialogueChoices.Input(List.of(new DialogueFilter("仓库", "上海")), "仓库", "", 1);
		var narrowed = api("/ask", Map.of("dataset", pick, "mode", "refine", "criteria", input, "parent", qty));
		assertEquals("20", narrowed.at("/answer/total").asString());
		assertEquals("asc", narrowed.at("/turn/intent/rank/order").asString());
		assertEquals(1, narrowed.at("/turn/intent/rank/limit").asInt());
		var current = narrowed.at("/turn/id").asString();
		var avg = new Datasets.Selection(pick.id(), 1, "库存金额", "avg", "档位", "", "", "", "");
		var preview = dialogue(avg, "reframePreview", "", current, 200);
		assertEquals("asc", reframe(avg, current, preview.path("stamp").asString(), 200).at("/turn/intent/rank/order").asString());
		for (var cmd : List.of("取消排名", "取消分组")) {
			var cleared = dialogue(pick, "dialog", cmd, current, 200);
			assertFalse(cleared.at("/turn/intent").has("rank"));
			assertEquals("20", cleared.at("/answer/total").asString());
		}
		assertEquals(top, dialogue(pick, "resume", "", parent, 200));
	}

	@Test
	void dialogueRankWords() throws Exception {
		var pick = new Datasets.Selection(vocabularySource(), 1, "库存量", "sum", "仓库", "", "", "", "");
		var original = nextTurn(pick, "按仓库统计最高库存金额", null, "58");
		for (var q : List.of("前 2 名", "只看前两名", "Top 2", "排名前二", "最高的2个")) {
			var t = dialogue(pick, "dialog", q, original, 200);
			assertEquals("58", t.at("/answer/total").asString());
			assertEquals(2, t.at("/turn/intent/rank/limit").asInt());
		}
		nextTurn(pick, "按仓库统计库存金额前1名", null, "107");
		nextTurn(pick, "按仓库统计记录数，从低到高", null, "3");
		nextTurn(pick, "按仓库统计库存金额最低的十个", null, "107");
		var q = dialogue(pick, "dialog", "按仓库统计库存金额后九十九名", null, 200);
		assertEquals(99, q.at("/turn/intent/rank/limit").asInt());
		assertEquals("asc", q.at("/turn/intent/rank/order").asString());
	}

	@Test
	void dialogueRankGuards() throws Exception {
		var pick = new Datasets.Selection(vocabularySource(), 1, "库存量", "sum", "仓库", "", "", "", "");
		var parent = nextTurn(pick, "库存金额", null, "107");
		for (var q : List.of("前1名", "按仓库前0名", "按仓库Top 101", "按仓库前1.5名", "按仓库前十十名", "按仓库前3名，后1名", "按仓库前1名未知", "取消排名", "按仓库前-2名", "只看仓库=前1名")) {
			dialogue(pick, "dialog", q, parent, 422);
		}
		assertEquals(1, dialogue(pick, "history", "", null, 200).path("items").size());
	}

	@Test
	void datasetDialogueFlow() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		String a = nextTurn(pick, "按仓库统计库存金额", null, "107");
		String b = nextTurn(pick, "只看上海", a, "88");
		String c = nextTurn(pick, "改按档位分组", b, "88");
		String d = nextTurn(pick, "只看重点", c, "58");
		String e = nextTurn(pick, "改看库存量", d, "8");
		String f = nextTurn(pick, "去掉档位筛选", e, "20");
		nextTurn(pick, "清除筛选，取消分组", f, "25");
		nextTurn(pick, "杭州呢", a, "19");
		nextTurn(pick, "上海的库存量", null, "20");
		nextTurn(pick, "改为平均", b, "44");
		nextTurn(pick, "只看仓库=杭州", b, "19");
		nextTurn(pick, "", null, "25");
		var replay = dialogue(pick, "resume", "", c, 200);
		assertEquals("档位", replay.at("/answer/group").asString());
		assertEquals(2, replay.at("/answer/groups").size());
		assertEquals("上海", replay.at("/turn/intent/filters/0/value").asString());
		assertEquals(12, dialogue(pick, "history", "", null, 200).path("items").size());
		for (var text : List.of("只看未知", "去掉仓库筛选", "预测明年库存金额", "库存量和库存金额", "清空未知", "只看仓库=上海，只看仓库=杭州", "只看档位=上海", "")) {
			dialogue(pick, "dialog", text, a, 422);
		}
		uid = 4;
		dialogue(pick, "resume", "", a, 409);
		assertEquals(0, dialogue(pick, "history", "", null, 200).path("items").size());
		dialogue(pick, "forget", "", null, 200);
		uid = 2001;
		assertEquals(12, dialogue(pick, "history", "", null, 200).path("items").size());
		dialogue(pick, "forget", "", null, 200);
		dialogue(pick, "dialog", "只看上海", b, 409);
		assertEquals(0, dialogue(pick, "history", "", null, 200).path("items").size());
	}

	@Test
	void dialoguePolicyAndSuggestion() throws Exception {
		String id = vocabularySource();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "");
		String turn = nextTurn(pick, "按仓库看库存量", null, "25");
		var rewrite = dialogue(pick, "suggest", "这些仓分别放了多少货", null, 200);
		assertEquals("按仓库统计库存量", rewrite.path("rewrite").asString());
		assertFalse(rewrite.has("answer"));
		assertFalse(dialogue(pick, "suggest", "超出范围", null, 200).has("rewrite"));
		assertEquals(1, dialogue(pick, "history", "", null, 200).path("items").size());
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		db.put(0, "policyHead", "org-13", uid, new Policies.Head("org-13", Store.id()));
		dialogue(pick, "dialog", "只看上海", turn, 409);
		uid = 4;
		String before = nextTurn(pick, "按仓库统计库存金额", null, "107");
		uid = 2001;
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of("库存金额"), List.of("仓库")), "");
		uid = 4;
		String scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var masked = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "", scope);
		dialogue(masked, "resume", "", before, 409);
		String valid = nextTurn(masked, "按仓库统计库存量", null, "20");
		dialogue(masked, "dialog", "只看上海", valid, 422);
		dialogue(masked, "dialog", "库存金额", valid, 422);
		dialogue(masked, "dialog", "只看仓库=上海", valid, 422);
		change = true;
		calls = 0;
		dialogue(masked, "resume", "", valid, 403);
	}

	@Test
	void directoryRequiresEligiblePolicyAndCurrentIdentity() throws Exception {
		String url = "/datasets/validate?readers";
		for (int i = 20; i <= 26; i++) {
			String key = "user-" + i;
			db.put(0, "policy", key, uid, new Policy(key, true, Access.REGIONS, Access.METRICS, true, 0));
		}
		db.put(0, "policy", "org-50", uid, new Policy("org-50", true, Access.REGIONS, Access.METRICS, false, 0));
		listUsers = true;
		assertTrue(api(url, Map.of("keyword", "")).path("items").isEmpty());
		var page = api(url, Map.of("keyword", "同名"));
		assertTrue(page.path("directory").asBoolean() && page.path("more").asBoolean());
		assertEquals(2, page.path("items").size());
		assertFalse(page.toString().contains("未授权联系方式"));
		var found = api(url, Map.of("ids", List.of("20", "26", "30"))).path("items");
		assertEquals(1, found.size());
		assertEquals("20", found.get(0).path("id").asString());
	}

	@Test
	void readerSelectionUsesPersonalScopeAndTenant() throws Exception {
		String url = "/datasets/validate?readers";
		for (int i = 1; i <= 12; i++) {
			String subject = "user-" + i;
			db.put(0, "policy", subject, uid, new Policy(subject, true, Access.REGIONS, Access.METRICS, i != 12, 0));
		}
		db.put(9, "policy", "user-17", uid, new Policy("user-17", true, Access.REGIONS, Access.METRICS, true, 0));
		var first = api(url, Map.of("page", 1));
		assertFalse(first.path("directory").asBoolean());
		assertEquals(10, first.path("items").size());
		assertTrue(first.path("more").asBoolean());
		assertEquals(1, api(url, Map.of("page", 2)).path("items").size());
		assertEquals(3, api(url, Map.of("keyword", "1", "page", 1)).path("items").size());
		assertEquals(1, api(url, Map.of("ids", List.of("2", "12", "17"))).path("items").size());
		for (var ids : List.of(List.of("1", "1"), List.of("2001"), List.of("01"), List.of("x"), java.util.Collections.nCopies(51, "1"))) {
			api(url, Map.of("ids", ids), 422);
		}
		api(url, Map.of("keyword", "%", "page", 1), 422);
	}

	@Test
	void vocabularyLineageFrozen() throws Exception {
		String id = vocabularySource();
		String url = "/definitions?dataset=" + id;
		var trace = api(url, null).path("lineage");
		assertEquals("price", trace.at("/fields/0/column").asString());
		assertEquals("CSV", trace.at("/sources/0/identity/object").asString());
		assertTrue(trace.at("/sources/0/frozen").asBoolean());
		assertFalse(trace.toString().contains("上海"));
		String src = trace.at("/sources/0/id").asString();
		db.put(0, "source", src, uid, new SourceController.Source(src, "变更后", "csv", "", true, 0, 2));
		var later = api(url, null).at("/lineage/sources/0");
		assertEquals("账本", later.at("/identity/name").asString());
		assertEquals(2, later.path("currentRevision").asInt());
		assertTrue(later.path("paused").asBoolean());
		for (int account : List.of(3, 4)) {
			uid = account;
			assertFalse(api(url, null).has("lineage"));
		}
	}

	@Test
	void vocabularyLineageLegacy() throws Exception {
		String id = vocabularySource();
		String url = "/definitions?dataset=" + id;
		db.remove(0, DatasetLineage.KIND, id + ":1");
		db.remove(0, DatasetSchema.KIND, id);
		var trace = api(url, null).path("lineage");
		assertEquals("账本", trace.at("/sources/0/identity/name").asString());
		assertFalse(trace.at("/sources/0/frozen").asBoolean());
		assertFalse(trace.at("/fields/0/type").isString());
		String src = trace.at("/sources/0/id").asString();
		db.put(0, "source", src, uid, new SourceController.Source(src, "变更后", "csv", "", false, 0, 2));
		assertFalse(api(url, null).at("/lineage/sources/0/identity").isObject());
		db.remove(0, "source", src);
		assertFalse(api(url, null).at("/lineage/sources/0/currentRevision").isNumber());
	}

	private String vocabularySource() throws Exception {
		return vocabularySource("0,30,上海,普通,12\n0,58,上海,重点,8\n0,19,杭州,普通,5");
	}

	private String vocabularySource(String rows) throws Exception {
		for (String subject : List.of("user-3", "user-4")) {
			db.put(0, "policy", subject, uid, new Policy(subject, true, Access.REGIONS, Access.METRICS, true, 0));
		}
		String src = source();
		var fields = List.of(new DatasetModel.Field(false, "price", "库存金额", "number", "sum", src),
			new DatasetModel.Field(false, "depot", "仓库", "text", "sum", src), new DatasetModel.Field(false, "level", "档位", "text", "sum", src),
			new DatasetModel.Field(false, "qty", "库存量", "number", "sum", src));
		var spec = new DatasetModel.Spec(null, 0, "计价", new DatasetModel.Relation(src, 1, "tenant", false, ""), null, true, fields, List.of("3", "4"),
			List.of());
		var data = new java.util.HashMap<String, Object>();
		data.put("spec", spec);
		data.put("files", Map.of(src, "tenant,price,depot,level,qty\n" + rows));
		var digest = api("/datasets/validate", Map.of("dataset", data)).path("digest").asString();
		data.putAll(Map.of("rows", 3, "total", "107", "digest", digest));
		return api("/datasets/publish", Map.of("dataset", data, "rollback", false)).path("id").asString();
	}

	private IndicatorMath.Rule measureRule(String code, String name, String op, String first, String second, String unit) {
		var c = "filter".equals(op) ? new Definitions.Condition("档位", "重点") : null;
		return new IndicatorMath.Rule(code, name, "运营", "定义" + name, "库存组", op, first, second, c, List.of("仓库", "档位"), unit, 2);
	}

	private String approveMeasure(String id, IndicatorMath.Rule rule, String baseline, String origin) throws Exception {
		String url = "?scope=metrics&dataset=" + id;
		var request = new DatasetIndicators.Form(1, baseline, "", origin, rule, "仓库", "");
		var trial = api("/definitions/preview" + url, request);
		var form = new DatasetIndicators.Form(1, baseline, "", origin, rule, "仓库", trial.path("stamp").asString());
		var ticket = api("/definitions" + url, form);
		var current = ticket.path("id").asString();
		var decision = new DatasetIndicators.Decision(rule.code(), current, 1, true, "");
		api("/definitions/review" + url, decision, 403);
		uid = 3;
		api("/definitions/review" + url, decision);
		api("/definitions/review" + url, decision, 409);
		uid = 2001;
		return current;
	}

	private IndicatorMath.Rule limitedMetric(String source, MetricFilter predicate) {
		return new IndicatorMath.Rule("range", "范围货值", "运营", "筛选库存", "库存组", "filter", source, "", null, List.of("仓库", "档位"), "元", 2, predicate);
	}

	@Test
	void crossFlow() throws Exception {
		var pick = boardPick(vocabularySource(), "");
		var data = dialogue(pick, "dialog", "按仓库和档位统计库存量", null, 200);
		var a = data.path("answer");
		assertEquals("25", a.path("total").asString());
		assertEquals("20", a.at("/groups/0/value").asString());
		assertEquals("档位", a.at("/cross/field").asString());
		assertEquals("17", a.at("/cross/columns/0/value").asString());
		assertEquals("12", a.at("/cross/columns/0/cells/0/value").asString());
		assertEquals(1, a.at("/cross/columns/1/cells").size());
		var parent = data.at("/turn/id").asString();
		var mean = dialogue(pick, "dialog", "看平均", parent, 200);
		assertEquals("8.333333", mean.at("/answer/total").asString());
		assertEquals("8.5", mean.at("/answer/cross/columns/0/value").asString());
		var flipped = dialogue(pick, "dialog", "交换行列，只看上海", parent, 200);
		assertEquals("20", flipped.at("/answer/total").asString());
		assertEquals("仓库", flipped.at("/answer/cross/field").asString());
		assertEquals("档位", flipped.at("/answer/group").asString());
		assertEquals(1, flipped.at("/answer/cross/columns").size());
		assertFalse(dialogue(pick, "dialog", "取消列分组", parent, 200).path("answer").has("cross"));
		assertFalse(dialogue(pick, "dialog", "改按档位分组", parent, 200).path("answer").has("cross"));
		assertFalse(dialogue(pick, "dialog", "取消分组", parent, 200).path("answer").has("cross"));
		dialogue(pick, "star", "", parent, 200);
		var star = dialogue(pick, "stars", "", null, 200).at("/items/0");
		assertEquals(a, runStar(pick, star, 200).path("answer"));
	}

	@Test
	void crossManual() throws Exception {
		String id = vocabularySource("0,30,上海,普通,0\n0,58,上海,重点,\n0,19,,普通,5");
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "", null, "档位");
		var a = api("/ask", Map.of("dataset", pick));
		assertEquals("0", a.at("/cross/columns/0/cells/0/value").asString());
		assertTrue(a.at("/cross/columns/0/cells/1/label").isNull());
		assertTrue(a.at("/cross/columns/1/value").isNull());
		assertTrue(a.at("/cross/columns/1/cells/0/value").isNull());
		var parent = nextTurn(pick, "按仓库统计库存量", null, "5");
		var trial = dialogue(pick, "reframePreview", "", parent, 200);
		assertEquals(a, trial.path("answer"));
		var result = api("/ask", Map.of("dataset", pick, "parent", parent, "mode", "reframe", "previewStamp", trial.path("stamp").asString()));
		assertEquals(a, result.path("answer"));
	}

	@Test
	void crossMetrics() throws Exception {
		var id = aliasSource();
		var a = approveMeasure(id, measureRule("warehouses", "覆盖仓数", "distinct", "仓库", "", "个"), "", "");
		var b = approveMeasure(id, measureRule("stock", "备货件数", "sum", "库存量", "", "件"), "", "");
		var c = approveMeasure(id, measureRule("rate", "仓均件数", "divide", b, a, "件/个"), "", "");
		var pick = boardPick(id, c);
		var x = dialogue(pick, "dialog", "按仓库、档位统计覆盖仓数", null, 200);
		assertEquals("2.00", x.at("/answer/total").asString());
		assertEquals("2.00", x.at("/answer/cross/columns/0/value").asString());
		assertEquals("1.00", x.at("/answer/cross/columns/1/value").asString());
		var rate = dialogue(pick, "dialog", "改看仓均件数", x.at("/turn/id").asString(), 200);
		assertEquals("12.50", rate.at("/answer/total").asString());
		assertEquals("8.50", rate.at("/answer/cross/columns/0/value").asString());
		assertEquals("12.00", rate.at("/answer/cross/columns/0/cells/0/value").asString());
	}

	@Test
	void crossTime() throws Exception {
		String id = balanceSource("0,2026-12-01,上海,12\n0,2026-12-01,杭州,5\n0,2026-12-02,上海,20", "37", "day");
		var end = approveMeasure(id, balanceRule("lastAt", "盘点日", List.of("仓库", "盘点日")), "", "");
		var x = dialogue(boardPick(id, end), "dialog", "按仓库与盘点日统计期末库存", null, 200);
		assertEquals("20.00", x.at("/answer/total").asString());
		assertTrue(x.at("/answer/groups/1/value").isNull());
		assertEquals("17.00", x.at("/answer/cross/columns/0/value").asString());
		assertEquals("5.00", x.at("/answer/cross/columns/0/cells/1/value").asString());
		String narrowed = approveMeasure(id, balanceRule("lastAt", "盘点日", List.of("仓库")), end, "");
		dialogue(boardPick(id, narrowed), "dialog", "按仓库与盘点日统计期末库存", null, 422);
	}

	@Test
	void crossLimits() throws Exception {
		var id = vocabularySource();
		for (var column : List.of("仓库", "库存量", "无效")) {
			var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "", null, column);
			api("/ask", Map.of("dataset", pick), 422);
			dialogue(pick, "dialog", "", null, 422);
		}
		var pick = boardPick(id, "");
		for (var text : List.of("按仓库和仓库统计库存量", "按仓库和档位和仓库统计库存量", "仓库档位库存量", "交换行列", "按仓库和库存量统计库存金额")) {
			dialogue(pick, "dialog", text, null, 422);
		}
		var from = nextTurn(pick, "库存量", null, "25");
		dialogue(pick, "dialog", "交换行列", from, 422);
	}

	@Test
	void crossBoard() throws Exception {
		var id = vocabularySource();
		var pick = boardPick(id, "");
		var from = nextTurn(pick, "按仓库和档位统计库存量", null, "25");
		String path = "/boards/render?dataset=" + id;
		var w = new DatasetBoards.Input(from, null, null, "分仓明细", "table", 8, "");
		var a = api(path, Map.of("dataset", pick, "widgets", List.of(w), "filters", Map.of("档位", "普通")));
		assertEquals("17", a.at("/widgets/0/answer/total").asString());
		assertEquals(1, a.at("/widgets/0/answer/cross/columns").size());
		var bad = new DatasetBoards.Input(from, null, null, "重复", "bar", 8, "档位");
		api(path, Map.of("dataset", pick, "widgets", List.of(bad)), 422);
	}

	@Test
	void crossScope() throws Exception {
		var id = vocabularySource();
		grantScope(id, scopeRule("user-4", true, List.of(), List.of("档位"), List.of()), "");
		uid = 4;
		var scope = api("/catalog", null).at("/datasets/0/scope").asString();
		var pick = new Datasets.Selection(id, 1, "库存量", "sum", "仓库", "", "", "", "", scope, "档位");
		dialogue(pick, "dialog", "按仓库和档位统计库存量", null, 422);
		api("/ask", Map.of("dataset", pick), 422);
	}

	private String balanceSource(String rows, String total, String role) throws Exception {
		for (String subject : List.of("user-3", "user-4", "org-13")) {
			db.put(0, "policy", subject, uid, new Policy(subject, true, Access.REGIONS, Access.METRICS, true, 0));
		}
		String src = source();
		var fields = List.of(new DatasetModel.Field(false, "qty", "库存量", "number", "sum", src), new DatasetModel.Field(false, "day", "盘点日", role, "sum", src),
			new DatasetModel.Field(false, "loc", "仓库", "text", "sum", src));
		var spec = new DatasetModel.Spec(null, 0, "盘点", new DatasetModel.Relation(src, 1, "tenant", false, ""), null, true, fields, List.of("3", "4"),
			List.of());
		var data = new java.util.HashMap<String, Object>();
		data.put("spec", spec);
		data.put("files", Map.of(src, "tenant,day,loc,qty\n" + rows));
		var digest = api("/datasets/validate", Map.of("dataset", data)).path("digest").asString();
		data.putAll(Map.of("rows", rows.lines().count(), "total", total, "digest", digest));
		return api("/datasets/publish", Map.of("dataset", data, "rollback", false)).path("id").asString();
	}

	private IndicatorMath.Rule dailyRule(List<String> axes) {
		return new IndicatorMath.Rule("daily", "日均库存", "仓储", "各有效日的合计平均", "库存组", "avgAt", "库存量", "", null, axes, "件", 2, null, null, List.of(), "盘点日");
	}

	@Test
	void periodAverageFlow() throws Exception {
		String id = balanceSource("0,2026-12-01,上海,12\n0,2026-12-01,杭州,5\n0,2026-12-02,上海,14\n0,2026-12-02,上海,6\n0,,杭州,100", "137", "day");
		var axes = List.of("仓库", "盘点日");
		var avg = approveMeasure(id, dailyRule(axes), "", "");
		var ask = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "日均库存", "metric", "仓库", "", "", "", avg)));
		assertEquals("18.50", ask.path("total").asString());
		assertEquals("16.00", ask.at("/groups/0/value").asString());
		assertEquals("5.00", ask.at("/groups/1/value").asString());
		assertEquals("按 1 期平均", ask.at("/calculation/report/groups/1/note").asString());
		var point = ask.at("/calculation/report/total/moments/0");
		assertEquals(1, point.path("undated").asInt());
		assertEquals("37", point.at("/periods/sum").asString());
		assertEquals(2, point.at("/periods/used").asInt());
		assertEquals("20", point.at("/periods/samples/1/sum").asString());
		var west = approveMeasure(id,
			new IndicatorMath.Rule("west", "西区日均", "仓储", "杭州日均", "库存组", "filter", avg, "", new Definitions.Condition("仓库", "杭州"), axes, "件", 2), "", "");
		var diff = approveMeasure(id, new IndicatorMath.Rule("gap", "库存差额", "仓储", "对比杭州", "库存组", "subtract", avg, west, null, axes, "件", 2), "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "库存差额", "metric", "", "", "", "", diff)));
		assertEquals("13.50", answer.path("total").asString());
		assertEquals(1, answer.at("/calculation/report/total/moments/1/periods/used").asInt());
	}

	@Test
	void periodAverageEmptyAndZero() throws Exception {
		String id = balanceSource("0,2026-10-01,上海,15\n0,2026-10-02,上海,5\n0,2026-11-01,上海,\n0,2026-12-01,上海,\n0,2026-12-02,杭州,0\n0,,南京,5", "25", "month");
		var avg = approveMeasure(id, dailyRule(List.of("仓库", "盘点日")), "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "日均库存", "metric", "盘点日", "", "", "", avg)));
		assertEquals("10.00", answer.path("total").asString());
		var stats = answer.at("/calculation/report/total/moments/0/periods");
		assertEquals(3, stats.path("observed").asInt());
		assertEquals(2, stats.path("used").asInt());
		assertTrue(stats.at("/samples/1/sum").isNull());
		assertEquals("0", stats.at("/samples/2/sum").asString());
		assertEquals("各期数值全部为空", answer.at("/calculation/report/groups/1/note").asString());
		var empty = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "日均库存", "metric", "", "仓库", "南京", "", avg)));
		assertTrue(empty.path("total").isNull());
		assertEquals("无有效时间", empty.at("/calculation/report/total/note").asString());
	}

	@Test
	void periodAverageAccess() throws Exception {
		String id = balanceSource("0,2026-12-01,上海,5", "5", "day");
		for (var rule : List.of(balanceRule("avgAt", null, List.of()), balanceRule("avgAt", "仓库", List.of()))) {
			api("/definitions/preview?scope=metrics&dataset=" + id, new DatasetIndicators.Form(1, "", "", "", rule, "", ""), 422);
		}
		var avg = approveMeasure(id, dailyRule(List.of("仓库")), "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "日均库存", "metric", "", "", "", "", avg)));
		assertTrue(answer.at("/calculation/report/total/moments/0/periods/samples").isEmpty());
		grantScope(id, scopeRule("user-4", true, List.of(), List.of(), List.of("盘点日")), "");
		uid = 4;
		var choice = api("/catalog", null).at("/datasets/0");
		assertFalse(choice.toString().contains("日均库存"));
		api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "日均库存", "metric", "", "", "", "", avg, choice.path("scope").asString())), 422);
	}

	@Test
	void periodAverageLimit() throws Exception {
		var rows = new java.util.ArrayList<String>();
		for (int i = 1; i <= 15; i++) {
			rows.add(String.format(java.util.Locale.ROOT, "0,2026-12-%02d,上海,%d", i, i));
		}
		String id = balanceSource(String.join("\n", rows), "120", "day");
		var avg = approveMeasure(id, dailyRule(List.of("仓库", "盘点日")), "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "日均库存", "metric", "", "", "", "", avg)));
		var stats = answer.at("/calculation/report/total/moments/0/periods");
		assertEquals(15, stats.path("used").asInt());
		assertEquals("8.00", answer.path("total").asString());
		assertEquals(12, stats.path("samples").size());
		assertEquals("2026-12-10", stats.at("/samples/6/time").asString());
	}

	private IndicatorMath.Rule balanceRule(String op, String date, List<String> axes) {
		boolean opening = "firstAt".equals(op);
		return new IndicatorMath.Rule(opening ? "opening" : "closing", opening ? "期初库存" : "期末库存", "仓储", "按盘点时间取值", "库存组", op, "库存量", "", null, axes, "件", 2,
			null, null, List.of(), date);
	}

	@Test
	void balanceFlow() throws Exception {
		String id = balanceSource("0,2026-12-01,上海,12\n0,2026-12-01,杭州,5\n0,2026-12-02,上海,14\n0,2026-12-02,上海,6\n0,,杭州,100", "137", "day");
		var axes = List.of("仓库", "盘点日");
		var start = approveMeasure(id, balanceRule("firstAt", "盘点日", axes), "", "");
		var end = approveMeasure(id, balanceRule("lastAt", "盘点日", axes), "", "");
		var ask = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "期末库存", "metric", "仓库", "", "", "", end)));
		assertEquals("20.00", ask.path("total").asString());
		assertEquals("20.00", ask.at("/groups/0/value").asString());
		assertTrue(ask.at("/groups/1/value").isNull());
		assertEquals("取数时点无记录", ask.at("/calculation/report/groups/1/note").asString());
		var point = ask.at("/calculation/report/total/moments/0");
		assertEquals("2026-12-02", point.path("time").asString());
		assertEquals(5, point.path("eligible").asInt());
		assertEquals(1, point.path("undated").asInt());
		assertEquals(2, point.path("selected").asInt());
		assertEquals(2, point.path("valid").asInt());
		var daily = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "期末库存", "metric", "盘点日", "", "", "", end)));
		assertEquals("20.00", daily.path("total").asString());
		assertEquals("17.00", daily.at("/groups/0/value").asString());
		assertEquals("20.00", daily.at("/groups/1/value").asString());
		var hangzhou = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "期末库存", "metric", "", "仓库", "杭州", "", end)));
		assertEquals("5.00", hangzhou.path("total").asString());
		var diff = new IndicatorMath.Rule("change", "库存变化", "仓储", "对比两次盘点", "库存组", "subtract", end, start, null, axes, "件", 2);
		var latest = approveMeasure(id, diff, "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "库存变化", "metric", "", "", "", "", latest)));
		assertEquals("3.00", answer.path("total").asString());
		assertEquals(2, answer.at("/calculation/report/total/moments").size());
		var filtered = new IndicatorMath.Rule("west", "西区库存", "仓储", "杭州期末", "库存组", "filter", end, "", new Definitions.Condition("仓库", "杭州"), axes, "件", 2);
		var version = approveMeasure(id, filtered, "", "");
		var west = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "西区库存", "metric", "", "", "", "", version)));
		assertEquals("5.00", west.path("total").asString());
		assertEquals("2026-12-01", west.at("/calculation/report/total/moments/0/time").asString());
	}

	@Test
	void balanceMissing() throws Exception {
		String id = balanceSource("0,2026-11-01,上海,15\n0,2026-12-01,上海,\n0,2026-12-02,杭州,0\n0,,南京,5", "20", "month");
		var end = approveMeasure(id, balanceRule("lastAt", "盘点日", List.of("仓库")), "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "期末库存", "metric", "", "", "", "", end)));
		assertEquals("0.00", answer.path("total").asString());
		assertEquals("2026-12", answer.at("/calculation/report/total/moments/0/time").asString());
		var empty = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "期末库存", "metric", "", "仓库", "上海", "", end)));
		assertTrue(empty.path("total").isNull());
		assertEquals("该时点数值全部为空", empty.at("/calculation/report/total/note").asString());
		var none = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "期末库存", "metric", "", "仓库", "南京", "", end)));
		assertTrue(none.path("total").isNull());
		assertEquals("无有效时间", none.at("/calculation/report/total/note").asString());
	}

	@Test
	void balanceInvalid() throws Exception {
		String id = balanceSource("0,2026-12-01,上海,5", "5", "day");
		var axes = List.of("仓库");
		for (var rule : List.of(balanceRule("sum", "盘点日", axes), balanceRule("firstAt", null, axes), balanceRule("lastAt", "库存量", axes),
			balanceRule("firstAt", "仓库", axes))) {
			api("/definitions/preview?scope=metrics&dataset=" + id, new DatasetIndicators.Form(1, "", "", "", rule, "", ""), 422);
		}
	}

	@Test
	void balanceAccess() throws Exception {
		String id = balanceSource("0,2026-12-01,上海,5", "5", "day");
		var end = approveMeasure(id, balanceRule("lastAt", "盘点日", List.of("仓库")), "", "");
		var filtered = new IndicatorMath.Rule("east", "东区库存", "仓储", "上海期末", "库存组", "filter", end, "", new Definitions.Condition("仓库", "上海"), List.of("仓库"), "件",
			2);
		var version = approveMeasure(id, filtered, "", "");
		grantScope(id, scopeRule("user-4", true, List.of(), List.of(), List.of("盘点日")), "");
		uid = 4;
		var choice = api("/catalog", null).at("/datasets/0");
		assertFalse(choice.toString().contains("期末库存"));
		assertFalse(choice.toString().contains("东区库存"));
		api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "期末库存", "metric", "", "", "", "", version, choice.path("scope").asString())), 422);
	}

	private String countSource(String rows) throws Exception {
		String id = rows == null ? vocabularySource() : vocabularySource(rows);
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		return id;
	}

	@Test
	void dimensionCounts() throws Exception {
		String id = countSource(null);
		var first = approveMeasure(id, measureRule("stores", "覆盖仓数", "distinct", "仓库", "", "个"), "", "");
		var pick = new Datasets.Selection(id, 1, "覆盖仓数", "metric", "档位", "", "", "", first);
		var answer = api("/ask", Map.of("dataset", pick, "text", "按档位统计覆盖仓数"));
		assertEquals("2.00", answer.path("total").asString());
		assertEquals("2.00", answer.at("/groups/0/value").asString());
		assertEquals("1.00", answer.at("/groups/1/value").asString());
		assertEquals(3, answer.at("/calculation/report/total/tally/present").asInt());
		assertEquals(2, answer.at("/calculation/report/total/tally/distinct").asInt());
		var second = approveMeasure(id, measureRule("known", "有仓记录", "nonempty", "仓库", "", "条"), "", "");
		assertEquals("3.00", api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "有仓记录", "metric", "", "", "", "", second))).path("total").asString());
		api("/ask", Map.of("dataset", pick), 409);
		for (String field : List.of("库存量", "不存在", "记录数")) {
			var invalid = measureRule("bad", "错误范围", "distinct", field, "", "个");
			api("/definitions/preview?scope=metrics&dataset=" + id, new DatasetIndicators.Form(1, "", "", "", invalid, "", ""), 422);
		}
	}

	@Test
	void dimensionCountMissing() throws Exception {
		String id = countSource("0,30,01,普通,12\n0,58,01,普通,8\n0,19,,重点,5");
		var first = approveMeasure(id, measureRule("stores", "覆盖仓数", "distinct", "仓库", "", "个"), "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "覆盖仓数", "metric", "档位", "", "", "", first)));
		assertEquals("1.00", answer.path("total").asString());
		assertEquals(3, answer.path("rows").asInt());
		assertEquals(2, answer.at("/calculation/report/total/tally/present").asInt());
		assertEquals("0.00", answer.at("/groups/1/value").asString());
		assertEquals("该维度全部为空", answer.at("/calculation/report/groups/1/note").asString());
		var second = approveMeasure(id, measureRule("known", "有仓记录", "nonempty", "仓库", "", "条"), "", "");
		assertEquals("2.00", api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "有仓记录", "metric", "", "", "", "", second))).path("total").asString());
		var price = approveMeasure(id, measureRule("rate", "平均每仓", "divide", second, first, "条/个"), "", "");
		var ratio = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "平均每仓", "metric", "档位", "", "", "", price)));
		assertTrue(ratio.at("/groups/1/value").isNull());
		assertEquals("2.00", ratio.path("total").asString());
	}

	@Test
	void dimensionCountDerived() throws Exception {
		String id = countSource("0,30,01,普通,12\n0,58,1,重点,8\n0,19,1,普通,5");
		var first = approveMeasure(id, measureRule("stores", "覆盖仓数", "distinct", "仓库", "", "个"), "", "");
		var high = approveMeasure(id, measureRule("high", "重点仓数", "filter", first, "", "个"), "", "");
		var answer = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "重点仓数", "metric", "仓库", "", "", "", high)));
		assertEquals("1.00", answer.path("total").asString());
		assertEquals("0.00", answer.at("/groups/0/value").asString());
		assertEquals("无匹配记录", answer.at("/calculation/report/groups/0/note").asString());
		assertEquals(1, answer.at("/calculation/report/total/tally/present").asInt());
		var base = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "覆盖仓数", "metric", "", "档位", "普通", "", high)));
		assertEquals("2.00", base.path("total").asString());
	}

	@Test
	void dimensionCountAccess() throws Exception {
		String id = countSource(null);
		var first = approveMeasure(id, measureRule("stores", "覆盖仓数", "distinct", "仓库", "", "个"), "", "");
		var high = approveMeasure(id, measureRule("high", "重点仓数", "filter", first, "", "个"), "", "");
		grantScope(id, scopeRule("user-4", true, List.of(), List.of(), List.of("仓库")), "");
		uid = 4;
		var choice = api("/catalog", null).at("/datasets/0");
		assertFalse(choice.toString().contains("覆盖仓数"));
		assertFalse(choice.toString().contains("重点仓数"));
		var pick = new Datasets.Selection(id, 1, "覆盖仓数", "metric", "", "", "", "", high, choice.path("scope").asString());
		api("/ask", Map.of("dataset", pick), 422);
	}

	@Test
	void indicatorRanges() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		var sh = new Definitions.Condition("仓库", "上海");
		var normal = new Definitions.Condition("档位", "普通");
		var hz = new Definitions.Condition("仓库", "杭州");
		var high = new Definitions.Condition("档位", "重点");
		var any = new MetricFilter("or", List.of(sh, normal), List.of());
		var either = new MetricFilter("or", List.of(hz), List.of(new MetricFilter("and", List.of(high, sh), List.of())));
		var a = approveMeasure(id, limitedMetric(first, any), "", "");
		var initial = new Datasets.Selection(id, 1, "范围货值", "metric", "仓库", "", "", "", a);
		assertEquals("107.00", api("/ask", Map.of("dataset", initial)).path("total").asString());
		var b = approveMeasure(id, limitedMetric(first, either), a, "");
		assertEquals("77.00", api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "范围货值", "metric", "", "", "", "", b))).path("total").asString());
		assertEquals("19.00", api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "范围货值", "metric", "", "仓库", "杭州", "", b))).path("total").asString());
		assertFalse(either.compatible(List.of(sh, normal)));
		assertTrue(either.compatible(List.of(hz, normal)));
		var share = approveMeasure(id, measureRule("portion", "范围占比", "percent", b, first, "%"), "", "");
		assertEquals("71.96", api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "范围占比", "metric", "", "", "", "", share))).path("total").asString());
		var restored = approveMeasure(id, limitedMetric(first, any), b, a);
		assertEquals("107.00",
			api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "范围货值", "metric", "", "", "", "", restored))).path("total").asString());
		grantScope(id, scopeRule("user-4", true, List.of("杭州"), List.of(), List.of()), "");
		uid = 4;
		var catalog = api("/catalog", null).toString();
		assertFalse(catalog.contains("范围货值"));
		assertFalse(catalog.contains("范围占比"));
		assertTrue(catalog.contains("库存总额"));
	}

	@Test
	void indicatorRangeBoundaries() throws Exception {
		String id = vocabularySource();
		String url = "/definitions/preview?scope=metrics&dataset=" + id;
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		var sh = new Definitions.Condition("仓库", "上海");
		var hz = new Definitions.Condition("仓库", "杭州");
		var high = new Definitions.Condition("档位", "重点");
		var leaf = MetricFilter.single(high);
		var two = new MetricFilter("and", List.of(sh), List.of(leaf));
		var three = new MetricFilter("or", List.of(hz), List.of(two));
		var four = new MetricFilter("and", List.of(high), List.of(three));
		assertEquals("77.00", api(url, new DatasetIndicators.Form(1, "", "", "", limitedMetric(first, three), "", "")).at("/report/total/value").asString());
		for (var bad : List.of(four, new MetricFilter("and", List.of(hz, high), List.of()), new MetricFilter("not", List.of(hz), List.of()),
			new MetricFilter("or", List.of(sh, sh), List.of()), new MetricFilter("and", List.of(), List.of()),
			new MetricFilter("and", java.util.Collections.nCopies(13, sh), List.of()), MetricFilter.single(new Definitions.Condition("仓库", "未知")),
			MetricFilter.single(new Definitions.Condition("库存金额", "30")))) {
			api(url, new DatasetIndicators.Form(1, "", "", "", limitedMetric(first, bad), "", ""), 422);
		}
		var legacy = measureRule("high", "重点金额", "filter", first, "", "元");
		assertFalse(db.json.writeValueAsString(legacy).contains("predicate"));
		approveMeasure(id, legacy, "", "");
		api(url, new DatasetIndicators.Form(1, "", "", "", limitedMetric(first, leaf), "", ""), 422);
		assertEquals(two.signature(), new MetricFilter("and", List.of(high, sh), List.of()).signature());
	}

	@Test
	void indicatorValiditySwitch() {
		String before = "2031-03-08T23:59";
		String start = "2031-03-09T00:00";
		String end = "2031-03-11T10:30";
		var money = measureRule("money", "库存总额", "sum", "库存金额", "", "元");
		var first = new IndicatorMath.Plan("a", 1, money, null, null);
		var next = new IndicatorMath.Plan("b", 2, money.during(new IndicatorValidity(start, end)), null, null);
		var replacement = new IndicatorMath.Plan("c", 3, next.rule(), null, null);
		var live = new DatasetIndicators.Catalog("a", List.of(first));
		var scheduled = IndicatorValidity.publish(live, next, before);
		var replaced = IndicatorValidity.publish(scheduled, replacement, before);
		var initial = IndicatorValidity.effective(replaced, before);
		assertEquals(first, initial.find("money"));
		assertTrue(initial.bridges().isEmpty());
		assertFalse(initial.id().equals(replaced.id()));
		assertEquals(replacement, IndicatorValidity.effective(replaced, start).find("money"));
		assertTrue(IndicatorValidity.effective(replaced, end).items().isEmpty());
		assertFalse(IndicatorValidity.effective(replaced, end).id().equals(initial.id()));
		var gap = new IndicatorMath.Plan("z", 1, money.during(new IndicatorValidity("", before)), null, null);
		var expired = new DatasetIndicators.Catalog("z", List.of(gap));
		assertTrue(IndicatorValidity.effective(IndicatorValidity.publish(expired, next, before), before).items().isEmpty());
	}

	@Test
	void indicatorValidityGuards() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		String url = "/definitions/preview?scope=metrics&dataset=" + id;
		var money = measureRule("money", "库存总额", "sum", "库存金额", "", "元");
		String first = "2099-03-01T14:30";
		String last = "2099-03-02T14:30";
		for (var range : List.of(new IndicatorValidity("", "2000-01-01T10:00"), new IndicatorValidity(first, first), new IndicatorValidity(last, first),
			new IndicatorValidity("2099-02-29T10:00", ""), new IndicatorValidity("2026-12-12T01:12:15", ""))) {
			api(url, new DatasetIndicators.Form(1, "", "", "", money.during(range), "", ""), 422);
		}
		String base = approveMeasure(id, money.during(new IndicatorValidity(first, last)), "", "");
		var filter = measureRule("important", "重点金额", "filter", base, "", "元");
		api(url, new DatasetIndicators.Form(1, "", "", "", filter, "", ""), 422);
		api(url, new DatasetIndicators.Form(1, "", "", "", filter.during(new IndicatorValidity(first, "")), "", ""), 422);
		var ok = new DatasetIndicators.Form(1, "", "", "", filter.during(new IndicatorValidity(first, last)), "", "");
		var stamp = api(url, ok).path("stamp").asString();
		var changed = new DatasetIndicators.Form(1, "", "", "", filter.during(new IndicatorValidity(first, "2099-03-02T14:29")), "", stamp);
		api("/definitions?scope=metrics&dataset=" + id, changed, 409);
	}

	@Test
	void indicatorValidityAccess() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var money = measureRule("money", "库存总额", "sum", "库存金额", "", "元");
		var first = approveMeasure(id, money, "", "");
		var next = measureRule("money", "下月最高额", "max", "库存金额", "", "元").during(new IndicatorValidity("2099-03-01T14:30", ""));
		var queued = approveMeasure(id, next, first, "");
		String workspace = "/definitions?scope=metrics&dataset=" + id;
		var data = api(workspace, null);
		assertEquals(queued, data.at("/registered/items/0/id").asString());
		assertEquals(first, data.at("/live/items/0/id").asString());
		var runtime = data.at("/live/id").asString();
		uid = 4;
		assertFalse(api("/catalog", null).toString().contains("下月最高额"));
		var selection = new Datasets.Selection(id, 1, "库存总额", "metric", "", "", "", "", runtime);
		assertEquals("107.00", api("/ask", Map.of("dataset", selection)).path("total").asString());
		api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "下月最高额", "metric", "", "", "", "", runtime)), 422);
		uid = 2001;
		var replacement = approveMeasure(id, money.during(new IndicatorValidity("", "2099-01-01T00:00")), queued, first);
		assertEquals(replacement, api(workspace, null).at("/live/items/0/id").asString());
		api("/ask", Map.of("dataset", selection), 409);
	}

	private IndicatorMath.Rule named(IndicatorMath.Rule r, String... words) {
		return new IndicatorMath.Rule(r.code(), r.name(), r.domain(), r.description(), r.owner(), r.op(), r.left(), r.right(), r.condition(), r.axes(),
			r.unit(), r.scale(), r.predicate(), r.validity(), List.of(words));
	}

	private String aliasSource() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		return id;
	}

	@Test
	void indicatorAliasFlow() throws Exception {
		String id = aliasSource();
		var money = measureRule("money", "库存总额", "sum", "库存金额", "", "元");
		assertFalse(db.json.writeValueAsString(money).contains("aliases"));
		var first = approveMeasure(id, money, "", "");
		var units = approveMeasure(id, measureRule("units", "在库件数", "sum", "库存量", "", "件"), "", "");
		var rule = named(measureRule("price", "综合单价", "divide", first, units, "元/件"), "均价", "每件均价");
		var price = approveMeasure(id, rule, "", "");
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", price);
		var response = dialogue(pick, "dialog", "按仓库统计每件均价", null, 200);
		assertEquals("4.28", response.at("/answer/total").asString());
		assertEquals("综合单价", response.at("/answer/measure").asString());
		assertEquals("每件均价", response.at("/turn/intent/query/indicatorAlias").asString());
		var parent = response.at("/turn/id").asString();
		var next = dialogue(pick, "dialog", "只看上海", parent, 200);
		assertEquals("4.40", next.at("/answer/total").asString());
		assertEquals("每件均价", next.at("/turn/intent/query/indicatorAlias").asString());
		assertFalse(dialogue(pick, "dialog", "改为在库件数", parent, 200).at("/turn/intent/query").has("indicatorAlias"));
		assertEquals("均价", dialogue(pick, "dialog", "均价，取消分组", parent, 200).at("/turn/intent/query/indicatorAlias").asString());
		api("/ask", Map.of("dataset", pick, "text", "平均每件均价"), 422);
		api("/ask", Map.of("dataset", pick, "text", "均价和库存总额"), 422);
		var replacement = approveMeasure(id, named(rule, "单位成本"), price, "");
		api("/ask", Map.of("dataset", pick, "text", "均价"), 409);
		var current = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", replacement);
		api("/ask", Map.of("dataset", current, "text", "均价"), 422);
		approveMeasure(id, rule, replacement, price);
		assertEquals("均价", api("/definitions?scope=metrics&dataset=" + id, null).at("/live/items/0/rule/aliases/0").asString());
	}

	@Test
	void indicatorAliasConflicts() throws Exception {
		String id = aliasSource();
		var money = measureRule("money", "库存总额", "sum", "库存金额", "", "元");
		String url = "/definitions/preview?scope=metrics&dataset=" + id;
		for (String word : List.of("库存总额", "库存金额", "仓库", "按仓库统计库存金额", "平均库存金额", "只看上海", "清除筛选", "求和", "记录数", "", "a b", "超".repeat(33))) {
			api(url, new DatasetIndicators.Form(1, "", "", "", named(money, word), "", ""), 422);
		}
		for (var bad : List.of(named(money, "总值", "总值"), named(money, "甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸", "子"))) {
			api(url, new DatasetIndicators.Form(1, "", "", "", bad, "", ""), 422);
		}
		approveMeasure(id, named(money, "上海普通库存额"), "", "");
		var form = new Vocabulary.Form(1, "", List.of(combined("上海")), "上海普通库存额", "", "");
		api("/definitions/preview?dataset=" + id, form, 422);
	}

	@Test
	void indicatorAliasSchedule() throws Exception {
		String id = aliasSource();
		var r = named(measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "现行货值");
		String old = approveMeasure(id, r, "", "");
		approveMeasure(id, named(r, "未来货值").during(new IndicatorValidity("2099-01-01T00:00", "")), old, "");
		for (String word : List.of("现行货值", "未来货值", "库存总额")) {
			var other = named(measureRule("units", "在库件数", "sum", "库存量", "", "件"), word);
			api("/definitions/preview?scope=metrics&dataset=" + id, new DatasetIndicators.Form(1, "", "", "", other, "", ""), 422);
		}
		uid = 4;
		var current = api("/catalog", null).at("/datasets/0/indicators");
		assertTrue(current.toString().contains("现行货值"));
		assertFalse(current.toString().contains("未来货值"));
	}

	@Test
	void indicatorAliasPolicy() throws Exception {
		String id = aliasSource();
		var version = approveMeasure(id, named(measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "存货总值"), "", "");
		grantScope(id, indicatorRule("user-4", false, "money"), "");
		uid = 4;
		var entry = api("/catalog", null).at("/datasets/0");
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", version, entry.path("scope").asString());
		assertEquals("107.00", dialogue(pick, "dialog", "存货总值", null, 200).at("/answer/total").asString());
		uid = 2001;
		grantScope(id, indicatorRule("user-4", false), "");
		uid = 4;
		var limited = api("/catalog", null).at("/datasets/0");
		assertFalse(limited.toString().contains("存货总值"));
		var denied = new Datasets.Selection(id, 1, "库存金额", "sum", "仓库", "", "", "", version, limited.path("scope").asString());
		dialogue(denied, "dialog", "存货总值", null, 422);
	}

	@Test
	void indicatorAliasConcurrent() throws Exception {
		String id = aliasSource();
		var money = named(measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "可用规模");
		String url = "?scope=metrics&dataset=" + id;
		var trial = api("/definitions/preview" + url, new DatasetIndicators.Form(1, "", "", "", money, "", ""));
		String stamp = trial.path("stamp").asString();
		api("/definitions" + url, new DatasetIndicators.Form(1, "", "", "", named(money, "另一名称"), "", stamp), 409);
		var pending = api("/definitions" + url, new DatasetIndicators.Form(1, "", "", "", money, "", stamp));
		approveMeasure(id, named(measureRule("units", "在库件数", "sum", "库存量", "", "件"), "可用规模"), "", "");
		uid = 3;
		api("/definitions/review" + url, new DatasetIndicators.Decision("money", pending.path("id").asString(), 1, true, ""), 422);
	}

	@Test
	void indicatorImpactPaths() throws Exception {
		String id = aliasSource();
		String url = "/definitions/preview?scope=metrics&dataset=" + id;
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String high = approveMeasure(id, measureRule("high", "重点金额", "filter", first, "", "元"), "", "");
		approveMeasure(id, measureRule("rate", "重点占比", "percent", high, first, "%"), "", "");
		var candidate = measureRule("money", "库存总额", "max", "库存金额", "", "元");
		var result = api(url, new DatasetIndicators.Form(1, first, "", "", candidate, "仓库", ""));
		assertEquals("107.00", result.at("/impact/baseline/total/value").asString());
		assertEquals("58.00", result.at("/report/total/value").asString());
		assertEquals(2, result.at("/impact/effects").size());
		assertEquals("0.00", result.at("/impact/effects/0/delta").asString());
		var rate = result.at("/impact/effects/1");
		assertEquals("54.21", rate.at("/before/value").asString());
		assertEquals("100.00", rate.at("/after/value").asString());
		assertEquals("45.79", rate.path("delta").asString());
		assertEquals(2, rate.path("paths").size());
		assertEquals("库存总额 v1 → 重点金额 v1 → 重点占比 v1", rate.at("/paths/0").asString());
		var other = measureRule("money", "库存总额", "max", "库存金额", "", "万元");
		var effects = api(url, new DatasetIndicators.Form(1, first, "", "", other, "", "")).at("/impact/effects");
		assertTrue(effects.get(0).path("after").isNull());
		assertTrue(effects.get(1).path("reason").asString().contains("单位"));
	}

	@Test
	void indicatorImpactConcurrent() throws Exception {
		String id = aliasSource();
		String url = "?scope=metrics&dataset=" + id;
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		var candidate = measureRule("money", "库存总额", "max", "库存金额", "", "元");
		var form = new DatasetIndicators.Form(1, first, "", "", candidate, "", "");
		String preview = "/definitions/preview" + url;
		String stale = api(preview, form).path("stamp").asString();
		approveMeasure(id, measureRule("high", "重点金额", "filter", first, "", "元"), "", "");
		api("/definitions" + url, new DatasetIndicators.Form(1, first, "", "", candidate, "", stale), 409);
		String fresh = api(preview, form).path("stamp").asString();
		String units = approveMeasure(id, measureRule("units", "在库件数", "sum", "库存量", "", "件"), "", "");
		var pending = api("/definitions" + url, new DatasetIndicators.Form(1, first, "", "", candidate, "", fresh));
		assertEquals(1, pending.at("/impact/effects").size());
		approveMeasure(id, measureRule("price", "综合单价", "divide", first, units, "元/件"), "", "");
		uid = 3;
		String ticket = pending.path("id").asString();
		api("/definitions/review" + url, new DatasetIndicators.Decision("money", ticket, 1, true, ""), 409);
		api("/definitions/review" + url, new DatasetIndicators.Decision("money", ticket, 1, false, "下游已变化"));
		uid = 4;
		noApproval = true;
		var reader = api("/definitions" + url, null);
		assertFalse(reader.has("history"));
		assertFalse(reader.toString().contains("impact"));
	}

	@Test
	void indicatorImpactSchedule() throws Exception {
		String id = aliasSource();
		String url = "/definitions/preview?scope=metrics&dataset=" + id;
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		var high = measureRule("high", "重点金额", "filter", first, "", "元");
		String active = approveMeasure(id, high, "", "");
		approveMeasure(id, high.during(new IndicatorValidity("2099-10-11T10:10", "")), active, "");
		var next = measureRule("money", "库存总额", "min", "库存金额", "", "元").during(new IndicatorValidity("", "2098-10-11T10:10"));
		var rows = api(url, new DatasetIndicators.Form(1, first, "", "", next, "", "")).at("/impact/effects");
		assertEquals(2, rows.size());
		assertFalse(rows.get(0).path("scheduled").asBoolean());
		assertTrue(rows.get(1).path("scheduled").asBoolean());
		assertTrue(rows.get(0).path("reason").asString().contains("失效时间"));
		assertTrue(rows.get(1).path("reason").asString().contains("不可用"));
	}

	@Test
	void indicatorLifecycle() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var money = measureRule("money", "库存总额", "sum", "库存金额", "", "元");
		String first = approveMeasure(id, money, "", "");
		String units = approveMeasure(id, measureRule("units", "在库件数", "sum", "库存量", "", "件"), "", "");
		String price = approveMeasure(id, measureRule("price", "综合单价", "divide", first, units, "元/件"), "", "");
		var pick = new Datasets.Selection(id, 1, "综合单价", "metric", "仓库", "", "", "", price);
		var answer = api("/ask", Map.of("dataset", pick, "text", "按仓库统计综合单价"));
		assertEquals("4.28", answer.path("total").asString());
		assertEquals("4.40", answer.at("/groups/0/value").asString());
		assertEquals("3.80", answer.at("/groups/1/value").asString());
		api("/ask", Map.of("dataset", pick, "text", "平均综合单价"), 422);
		String high = approveMeasure(id, measureRule("high", "重点金额", "filter", first, "", "元"), "", "");
		String percent = approveMeasure(id, measureRule("rate", "重点占比", "percent", high, first, "%"), "", "");
		var share = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "重点占比", "metric", "仓库", "", "", "", percent)));
		assertEquals("54.21", share.path("total").asString());
		assertEquals("65.91", share.at("/groups/0/value").asString());
		assertTrue(share.at("/groups/1/value").isNull());
		api("/ask", Map.of("dataset", pick), 409);
		String next = approveMeasure(id, measureRule("money", "库存总额", "max", "库存金额", "", "元"), first, "");
		var still = api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "综合单价", "metric", "", "", "", "", next)));
		assertEquals("4.28", still.path("total").asString());
		assertEquals(first, still.at("/calculation/plan/left/id").asString());
		String restored = approveMeasure(id, money, next, first);
		assertEquals(3,
			api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "库存总额", "metric", "", "", "", "", restored))).at("/calculation/plan/version").asInt());
		uid = 99;
		api("/definitions?scope=metrics&dataset=" + id, null, 403);
		api("/ask", Map.of("dataset", pick), 403);
	}

	@Test
	void indicatorBoundaries() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		String url = "?scope=metrics&dataset=" + id;
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String count = approveMeasure(id, measureRule("counter", "批次数", "count", "记录数", "", "批"), "", "");
		for (var rule : List.of(measureRule("dup", "重复", "sum", "库存金额", "", "万元"), measureRule("bad", "非法", "add", first, count, "元"),
			measureRule("invalid", "仓库", "min", "库存金额", "", "元"), measureRule("missing", "隐列", "sum", "单价", "", "元"),
			new IndicatorMath.Rule("noaxis", "越界", "分类", "说明", "管理", "divide", first, count, null, List.of("越界"), "元/批", 2))) {
			api("/definitions/preview" + url, new DatasetIndicators.Form(1, "", "", "", rule, "", ""), 422);
		}
		var zero = measureRule("zero", "相减结果", "subtract", first, first, "元");
		String sub = approveMeasure(id, zero, "", "");
		var preview = api("/definitions/preview" + url,
			new DatasetIndicators.Form(1, "", "", "", measureRule("div", "比率", "percent", first, sub, "%"), "仓库", ""));
		assertEquals("分母为零", preview.at("/report/total/note").asString());
		assertEquals("0", preview.at("/report/total/right").asString());
		assertTrue(preview.at("/report/total/value").isNull());
		var cycle = measureRule("money", "库存总额", "add", first, sub, "元");
		api("/definitions/preview" + url, new DatasetIndicators.Form(1, first, "", "", cycle, "", ""), 422);
		var t = new Vocabulary.Term("批次数", List.of(), "业务", "对象", "统计", "库存金额", null);
		api("/definitions/preview?dataset=" + id, new Vocabulary.Form(1, "", List.of(t), "批次数", "", ""), 422);
	}

	private IndicatorMath.Rule carryRule(String code, String name, String op, String left, String right, String unit) {
		return new IndicatorMath.Rule(code, name, "运营", "换版" + name, "库存组", op, left, right, null, List.of("库区", "档位"), unit, 2);
	}

	private String carryPublish(String url, IndicatorMath.Rule rule, String source) throws Exception {
		var ref = new IndicatorTransfer.Link(1, source);
		var preview = api("/definitions/preview" + url, new DatasetIndicators.Form(2, "", "", "", rule, "库区", "", ref));
		String stamp = preview.path("stamp").asString();
		var entry = api("/definitions" + url, new DatasetIndicators.Form(2, "", "", "", rule, "库区", stamp, ref));
		String ticket = entry.path("id").asString();
		uid = 3;
		var done = api("/definitions/review" + url, new DatasetIndicators.Decision(rule.code(), ticket, 2, true, ""));
		assertEquals(source, done.at("/form/transfer/id").asString());
		assertFalse(done.has("priorTotal"));
		uid = 2001;
		return ticket;
	}

	@Test
	void indicatorTransferGap() throws Exception {
		String id = countSource(null);
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String route = "?dataset=" + id;
		transferVersion(route, true);
		transferVersion(route, true);
		var url = route + "&scope=metrics";
		var old = api("/definitions" + url, null).path("previous");
		assertEquals(1, old.path("version").asInt());
		assertEquals(first, old.at("/items/0/id").asString());
		assertFalse(old.toString().contains("column"));
		var rule = carryRule("money", "库存总额", "sum", "库存金额", "", "元");
		var link = new IndicatorTransfer.Link(1, first);
		var form = new DatasetIndicators.Form(3, "", "", "", rule, "库区", "", link);
		var trial = api("/definitions/preview" + url, form);
		assertEquals("107.00", trial.at("/priorTotal/value").asString());
		assertEquals("88.00", trial.at("/report/groups/0/value").asString());
		api("/definitions" + url, new DatasetIndicators.Form(3, "", "", "", rule, "库区", trial.path("stamp").asString()), 409);
		uid = 3;
		assertFalse(api("/definitions" + url, null).has("previous"));
		api("/definitions/preview" + url, form, 403);
	}

	@Test
	void indicatorTransferEdges() throws Exception {
		String id = countSource(null);
		String money = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String units = approveMeasure(id, measureRule("units", "在库件数", "sum", "库存量", "", "件"), "", "");
		String price = approveMeasure(id, measureRule("price", "综合单价", "divide", money, units, "元/件"), "", "");
		String route = "?dataset=" + id;
		transferVersion(route, true);
		var url = route + "&scope=metrics";
		String preview = "/definitions/preview" + url;
		var link = new IndicatorTransfer.Link(1, price);
		var wrong = carryRule("price", "综合单价", "divide", money, units, "元/件");
		api(preview, new DatasetIndicators.Form(2, "", "", "", wrong, "", "", link), 409);
		String a = carryPublish(url, carryRule("money", "库存总额", "sum", "库存金额", "", "元"), money);
		String b = carryPublish(url, carryRule("units", "在库件数", "sum", "库存量", "", "件"), units);
		var reverse = carryRule("price", "综合单价", "divide", b, a, "元/件");
		api(preview, new DatasetIndicators.Form(2, "", "", "", reverse, "", "", link), 422);
		var value = carryRule("price", "综合单价", "divide", a, b, "元/件");
		String result = carryPublish(url, value, price);
		api(preview, new DatasetIndicators.Form(2, "", "", "", value, "", "", link), 409);
		var pick = new Datasets.Selection(id, 2, "综合单价", "metric", "库区", "", "", "", result);
		assertEquals("4.28", api("/ask", Map.of("dataset", pick)).path("total").asString());
	}

	@Test
	void indicatorTransferDraft() throws Exception {
		var id = countSource(null);
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String route = "?dataset=" + id;
		transferVersion(route, true);
		String url = route + "&scope=metrics";
		var link = new IndicatorTransfer.Link(1, first);
		var rule = carryRule("money", "库存总额", "sum", "库存金额", "", "元");
		var form = new DatasetIndicators.Form(2, "", "", "", rule, "", "", link);
		var draft = api("/definitions" + url + "&action=draft", form);
		var preview = "/definitions/preview" + url;
		api(preview, form, 409);
		var revision = draft.path("id").asString();
		api(preview, new DatasetIndicators.Form(2, "", revision, "", rule, "", ""), 409);
		api(preview, new DatasetIndicators.Form(2, "", revision, "", rule, "", "", link));
		transferVersion(route, true);
		assertEquals(0, api("/definitions" + url, null).path("drafts").size());
		api(preview, new DatasetIndicators.Form(2, "", revision, "", rule, "", "", link), 409);
	}

	@Test
	void indicatorTransferGuards() throws Exception {
		var id = countSource(null);
		String first = approveMeasure(id, measureRule("money", "库存总额", "sum", "库存金额", "", "元"), "", "");
		String route = "?dataset=" + id;
		transferVersion(route, true);
		var url = route + "&scope=metrics";
		var rule = carryRule("money", "库存总额", "sum", "库存金额", "", "元");
		var link = new IndicatorTransfer.Link(1, first);
		var preview = "/definitions/preview" + url;
		api(preview, new DatasetIndicators.Form(2, "", "", "", rule, "", "", new IndicatorTransfer.Link(1, "other")), 409);
		api(preview, new DatasetIndicators.Form(2, "", "", "", rule, "", "", new IndicatorTransfer.Link(2, first)), 409);
		api(preview, new DatasetIndicators.Form(2, "", "", first, rule, "", "", link), 422);
		var changed = carryRule("money", "库存总额", "max", "库存金额", "", "元");
		api(preview, new DatasetIndicators.Form(2, "", "", "", changed, "", "", link), 422);
		transferVersion(route, false);
		transferVersion(route, true);
		assertFalse(api("/definitions" + url, null).has("previous"));
	}

	private String priorGrants() throws Exception {
		var id = aliasSource();
		grantScope(id, warehouseRows("org-13"), "");
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of("库存金额"), List.of("仓库")), "org-13");
		transferVersion("?dataset=" + id, true);
		return id;
	}

	private GrantTransfer.Request transferGrants(String id, String qty, String stamp) throws Exception {
		var state = api("/policies?dataset=" + id, null).path("state");
		return new GrantTransfer.Request(state.path("version").asInt(), state.path("revision").asString(), 1,
			Map.of("仓库", "库区", "档位", "档位", "库存金额", "库存金额", "库存量", qty), Map.of(), stamp);
	}

	@Test
	void grantTransferBatch() throws Exception {
		var id = priorGrants();
		transferVersion("?dataset=" + id, true);
		var endpoint = "/policies?dataset=" + id;
		var before = api(endpoint, null);
		assertEquals(1, before.at("/previous/version").asInt());
		assertEquals(0, before.at("/state/rules").size());
		var report = api(endpoint + "&action=transferPreview", transferGrants(id, "@drop", ""));
		assertEquals("库存量", report.at("/hidden/0").asString());
		assertEquals(2, report.at("/entries/1/matched").asInt());
		assertEquals("库区", report.at("/entries/0/rule/masked/0").asString());
		assertEquals("库区", report.at("/entries/1/rule/alternatives/0/0/field").asString());
		assertFalse(report.at("/entries/0/rule/indicatorScope/all").asBoolean());
		assertTrue(api(endpoint, null).at("/state/rules").isEmpty());
		var body = transferGrants(id, "@drop", report.path("stamp").asString());
		var next = api(endpoint + "&action=transferApply", body);
		assertEquals(2, next.path("rules").size());
		for (var rule : next.path("rules")) {
			assertFalse(rule.path("enabled").asBoolean());
		}
		api(endpoint + "&action=transferApply", body, 409);
		var after = api(endpoint, null);
		assertFalse(after.has("previous"));
		assertEquals(1, after.at("/history/0/sourceVersion").asInt());
		assertEquals(4, after.path("history").size());
		uid = 4;
		assertTrue(api("/catalog", null).path("datasets").isEmpty());
	}

	@Test
	void grantTransferStale() throws Exception {
		var id = priorGrants();
		var input = transferGrants(id, "库存量", "");
		var endpoint = "/policies?dataset=" + id + "&action=";
		var preview = endpoint + "transferPreview";
		var stamp = api(preview, input).path("stamp").asString();
		api(endpoint + "transferApply", transferGrants(id, "@drop", stamp), 409);
		api(preview, transferGrants(id, "库存金额", ""), 422);
		api(preview, transferGrants(id, "库区", ""), 422);
		api(preview, new GrantTransfer.Request(2, input.base(), 1, Map.of("仓库", "@drop", "档位", "档位", "库存金额", "库存金额", "库存量", "库存量"), Map.of(), ""), 422);
		api(preview, new GrantTransfer.Request(2, input.base(), 2, input.mapping(), Map.of(), ""), 409);
		uid = 4;
		api(preview, input, 403);
		uid = 2001;
		var rule = scopeRule("user-4", true, List.of(), List.of(), List.of());
		var trial = api(endpoint + "preview", new DatasetPolicies.Form(2, input.base(), rule, "", ""));
		api(endpoint + "apply", new DatasetPolicies.Form(2, input.base(), rule, "", trial.path("stamp").asString()));
		api(endpoint + "transferApply", new GrantTransfer.Request(2, input.base(), 1, input.mapping(), Map.of(), stamp), 409);
		assertFalse(api("/policies?dataset=" + id, null).has("previous"));
	}

	@Test
	void grantTransferValues() throws Exception {
		var id = priorGrants();
		var snapshot = db.need(0, "datasetValues", id + ":2", DatasetModel.Snapshot.class);
		var next = snapshot.groups().stream()
			.map(g -> new DatasetModel.Group(g.dimensions().stream().map(s -> "上海".equals(s) ? "浦东" : s).toList(), g.values(), g.rows())).toList();
		db.put(0, "datasetValues", id + ":2", uid, new DatasetModel.Snapshot(snapshot.summary(), next));
		var path = "/policies?dataset=" + id + "&action=transferPreview";
		var input = transferGrants(id, "库存量", "");
		api(path, input, 422);
		api(path, new GrantTransfer.Request(2, input.base(), 1, input.mapping(), Map.of("仓库", Map.of("上海", "无效")), ""), 422);
		var result = api(path, new GrantTransfer.Request(2, input.base(), 1, input.mapping(), Map.of("仓库", Map.of("上海", "浦东")), ""));
		assertEquals("浦东", result.at("/entries/0/rule/rows/0/values/0").asString());
		assertEquals("浦东", result.at("/entries/1/rule/rows/0/values/0").asString());
	}

	@Test
	void grantTransferBarrier() throws Exception {
		var id = priorGrants();
		transferVersion("?dataset=" + id, false);
		transferVersion("?dataset=" + id, true);
		assertFalse(api("/policies?dataset=" + id, null).has("previous"));
		api("/policies?dataset=" + id + "&action=transferPreview", transferGrants(id, "库存量", ""), 409);
	}

	private void transferVersion(String route, boolean active) {
		String id = route.substring("?dataset=".length());
		var h = db.need(0, Datasets.HEAD, id, Datasets.Head.class);
		var spec = h.spec();
		var fields = spec.fields().stream().map(f -> "仓库".equals(f.label()) ? new DatasetModel.Field(false, f.column(), "库区", f.role(), f.op(), f.source()) : f)
			.toList();
		var readers = DatasetScope.state(db, 0, h).revision().isEmpty() ? spec.readers() : List.<String> of();
		var updated = new DatasetModel.Spec(id, h.version(), spec.name(), spec.main(), null, true, fields, readers, List.of());
		var next = new Datasets.Head(id, h.version() + 1, h.owner(), updated, h.summary(), h.digest(), active, h.time(), null);
		var key = id + ":" + next.version();
		db.put(0, Datasets.HEAD, id, uid, next);
		db.put(0, "datasetVersion", key, uid, next);
		if (active) {
			db.put(0, "datasetValues", key, uid, db.need(0, "datasetValues", id + ":1", DatasetModel.Snapshot.class));
		}
	}

	private VocabularyTransfer.Request copyTerms(int version, String source, String field, List<String> values) {
		return new VocabularyTransfer.Request(version, source, Map.of("仓库", "库区", "档位", "档位", "库存金额", field),
			List.of(new VocabularyTransfer.Pick("沪仓常规货值", values)));
	}

	@Test
	void transferGap() throws Exception {
		var route = bookRoute();
		var source = releaseBook(route, "", combined("上海"));
		transferVersion(route, true);
		transferVersion(route, true);
		var workspace = api("/definitions" + route, null);
		assertEquals(1, workspace.path("previousVersion").asInt());
		assertEquals(source, workspace.at("/previous/id").asString());
		assertFalse(workspace.path("previousFields").toString().contains("column"));
		var result = api("/definitions/preview" + route + "&scope=transfer", copyTerms(3, source, "库存金额", List.of("普通", "上海")));
		assertEquals("30", result.at("/examples/0/total").asString());
		assertEquals("库区", result.at("/terms/0/additional/0/field").asString());
		assertFalse(result.has("stamp"));
		assertEquals(0, api("/definitions" + route, null).at("/live/version").asInt());
	}

	@Test
	void transferPicks() throws Exception {
		var route = bookRoute();
		var source = releaseBook(route, "", combined("上海"));
		transferVersion(route, true);
		var path = "/definitions/preview" + route + "&scope=transfer";
		for (var input : List.of(copyTerms(2, source, "库区", List.of("普通", "上海")), copyTerms(2, source, "库存金额", List.of("普通", "旧仓")),
			copyTerms(2, source, "库存金额", List.of("重点", "杭州")))) {
			var result = api(path, input);
			assertEquals(1, result.path("issues").size());
			assertEquals(0, result.path("terms").size());
		}
		api(path, copyTerms(2, source, "库存金额", List.of("普通")), 422);
		api(path, new VocabularyTransfer.Request(2, source, Map.of(), List.of(new VocabularyTransfer.Pick("无关", List.of()))), 422);
		assertEquals("58", api(path, copyTerms(2, source, "库存金额", List.of("重点", "上海"))).at("/examples/0/total").asString());
	}

	@Test
	void transferGuards() throws Exception {
		var route = bookRoute();
		var source = releaseBook(route, "", guided("运营", "库存价值", "请另查件数"));
		transferVersion(route, true);
		var path = "/definitions/preview" + route + "&scope=transfer";
		var input = new VocabularyTransfer.Request(2, source, Map.of("库存金额", "库存金额"), List.of(new VocabularyTransfer.Pick("货值", List.of())));
		assertEquals("运营", api(path, input).at("/terms/0/guide/owner").asString());
		api(path, copyTerms(2, "其他", "库存金额", List.of()), 409);
		api(path, copyTerms(1, source, "库存金额", List.of()), 409);
		uid = 3;
		assertFalse(api("/definitions" + route, null).has("previous"));
		api(path, input, 403);
		uid = 2001;
		api("/definitions" + route + "&action=draft", new Vocabulary.Form(2, "", List.of(), "", "", ""));
		api(path, input, 409);
		assertFalse(api("/definitions" + route, null).has("previous"));
	}

	@Test
	void transferBarrier() throws Exception {
		var route = bookRoute();
		releaseBook(route, "", combined("上海"));
		transferVersion(route, false);
		transferVersion(route, true);
		assertFalse(api("/definitions" + route, null).has("previous"));
	}

	private Vocabulary.Term combined(String warehouse) {
		return new Vocabulary.Term("沪仓常规货值", List.of("上海普通库存额"), "供应链", "库存", "上海普通批次", "库存金额", new Definitions.Condition("档位", "普通"),
			List.of(new Definitions.Condition("仓库", warehouse)));
	}

	private String releaseBook(String route, String base, Vocabulary.Term term) throws Exception {
		var terms = List.of(term);
		var trial = api("/definitions/preview" + route, new Vocabulary.Form(1, base, terms, term.name(), "", ""));
		var form = new Vocabulary.Form(1, base, terms, term.name(), trial.path("stamp").asString(), "");
		var id = api("/definitions" + route, form).path("id").asString();
		uid = 3;
		api("/definitions/review" + route, Map.of("id", id, "version", 1, "approve", true, "reason", ""));
		uid = 2001;
		return id;
	}

	private String bookRoute() throws Exception {
		String id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		return "?dataset=" + id;
	}

	@Test
	void vocabularyRestoreFlow() throws Exception {
		var route = bookRoute();
		var url = "/definitions/restore" + route;
		String first = releaseBook(route, "", combined("上海"));
		String second = releaseBook(route, first, combined("杭州"));
		assertEquals(first, api("/definitions" + route, null).path("prior").asString());
		var comparison = api(url, new Vocabulary.Restore("compare", 1, first, second, "", ""));
		assertEquals("30", comparison.at("/target/answer/total").asString());
		assertEquals("19", comparison.at("/active/answer/total").asString());
		var stamp = comparison.path("stamp").asString();
		var request = new Vocabulary.Restore("submit", 1, first, second, stamp, "核对仓库");
		api(url, new Vocabulary.Restore("submit", 1, first, second, stamp, " "), 422);
		var ticket = api(url, request);
		assertEquals(first, ticket.at("/recovery/source").asString());
		assertEquals(second, api("/definitions" + route, null).at("/live/id").asString());
		api(url, request, 409);
		var review = Map.of("id", ticket.path("id").asString(), "version", 1, "approve", true, "reason", "");
		api("/definitions/review" + route, review, 403);
		uid = 3;
		api("/definitions/review" + route, review);
		uid = 2001;
		var current = api("/definitions" + route, null);
		assertEquals(3, current.at("/live/version").asInt());
		assertEquals(second, current.path("prior").asString());
		assertEquals("核对仓库", current.at("/history/0/recovery/reason").asString());
		api(url, request, 409);
		var same = api(url, new Vocabulary.Restore("compare", 1, first, ticket.path("id").asString(), "", ""));
		api(url, new Vocabulary.Restore("submit", 1, first, ticket.path("id").asString(), same.path("stamp").asString(), "内容相同"), 422);
	}

	@Test
	void vocabularyRestoreGuards() throws Exception {
		var route = bookRoute();
		String url = "/definitions/restore" + route;
		var first = releaseBook(route, "", combined("上海"));
		var second = releaseBook(route, first, new Vocabulary.Term("其他货值", List.of(), "物流", "库存", "按仓汇总", "库存金额", null));
		var compare = new Vocabulary.Restore("compare", 1, first, second, "", "");
		var result = api(url, compare);
		assertTrue(result.at("/active/error").isString());
		assertFalse(result.get("active").hasNonNull("answer"));
		api(url, new Vocabulary.Restore("submit", 1, first, second, "fake", "冲突"), 409);
		api(url, new Vocabulary.Restore("compare", 1, second, second, "", ""), 422);
		api(url, new Vocabulary.Restore("compare", 2, first, second, "", ""), 409);
		var other = bookRoute();
		api("/definitions/restore" + other, new Vocabulary.Restore("compare", 1, first, "", "", ""), 409);
		api("/definitions" + route + "&action=draft", new Vocabulary.Form(1, second, List.of(), "", "", ""));
		api(url, new Vocabulary.Restore("submit", 1, first, second, result.path("stamp").asString(), "覆盖草稿"), 409);
		uid = 3;
		api(url, compare, 403);
		assertFalse(api("/definitions" + route, null).has("prior"));
		uid = 99;
		api(url, compare, 403);
	}

	@Test
	void vocabularyRestoreChain() throws Exception {
		var route = bookRoute();
		var versions = new java.util.ArrayList<String>();
		String live = "";
		for (int i = 0; i < 14; i++) {
			live = releaseBook(route, live, combined(i % 2 == 0 ? "上海" : "杭州"));
			versions.add(live);
		}
		var workspace = api("/definitions" + route, null);
		assertEquals(12, workspace.path("history").size());
		var prior = workspace.path("prior").asString();
		for (int i = 12; i >= 0; i--) {
			assertEquals(versions.get(i), prior);
			var result = api("/definitions/restore" + route, new Vocabulary.Restore("compare", 1, prior, live, "", ""));
			prior = result.path("prior").asString();
		}
		assertEquals("", prior);
	}

	private String termPath(String id) {
		return "/definitions/preview?scope=import&dataset=" + id;
	}

	private String termSheet(String content) {
		return "\uFEFF术语,绑定字段,业务释义,同义词,业务域,业务对象\n" + content;
	}

	private Vocabulary.Form emptyBook() {
		return new Vocabulary.Form(1, "", List.of(), "", "", "");
	}

	@Test
	void termImportMerge() throws Exception {
		String id = vocabularySource();
		var previous = new Vocabulary.Term("货值", List.of(), "供应链", "存货", "旧说明", "库存金额", null);
		var depot = new Vocabulary.Term("库房", List.of(), "供应链", "库房", "仓库名称", "仓库", null);
		var form = new Vocabulary.Form(1, "", List.of(previous, depot), "", "", "");
		var file = termSheet("货值,库存金额,\"期末,货值\n说明\",库存市值；库存价值,供应链,存货\n件数,库存量,库存件数,,供应链,存货");
		var input = new VocabularyImport.Request(form, file, null);
		var result = api(termPath(id), input);
		assertEquals(3, result.path("terms").size());
		assertEquals("旧说明", result.at("/terms/0/description").asString());
		assertFalse(result.at("/lines/0/included").asBoolean());
		assertTrue(result.at("/lines/1/included").asBoolean());
		assertFalse(result.has("stamp"));
		var replaced = api(termPath(id), new VocabularyImport.Request(form, file, List.of(2, 3)));
		assertEquals("期末,货值\n说明", replaced.at("/terms/0/description").asString());
		assertEquals("库存价值", replaced.at("/terms/0/aliases/1").asString());
		assertEquals("库房", replaced.at("/terms/1/name").asString());
		assertEquals("件数", replaced.at("/terms/2/name").asString());
		assertFalse(api("/definitions?dataset=" + id, null).hasNonNull("draft"));
		var same = api(termPath(id), new VocabularyImport.Request(form, termSheet("货值,库存金额,旧说明,,供应链,存货"), null));
		assertTrue(same.at("/lines/0/same").asBoolean());
		assertTrue(same.path("terms").isEmpty());
	}

	@Test
	void termImportConflicts() throws Exception {
		String url = termPath(vocabularySource());
		var file = termSheet("货值,库存金额,期末货值,存货,供应链,存货\n件数,库存量,库存件数,存货,供应链,存货\n库房,隐藏列,仓库地点,,供应链,仓库");
		var result = api(url, new VocabularyImport.Request(emptyBook(), file, null));
		assertTrue(result.path("terms").isEmpty());
		assertTrue(result.at("/lines/0/issue").asString().contains("重名"));
		assertTrue(result.at("/lines/1/issue").asString().contains("重名"));
		assertTrue(result.at("/lines/2/issue").asString().contains("公开"));
		assertEquals(1, api(url, new VocabularyImport.Request(emptyBook(), file, List.of(2))).path("terms").size());
		for (var ids : List.of(List.of(4), List.of(2, 2), List.of(5), List.of(1))) {
			api(url, new VocabularyImport.Request(emptyBook(), file, ids), 422);
		}
		var duplicate = api(url, new VocabularyImport.Request(emptyBook(), file.replace("件数", "货值"), null));
		assertTrue(duplicate.at("/lines/0/issue").asString().contains("文件内"));
	}

	@Test
	void termImportColumns() throws Exception {
		var url = termPath(vocabularySource());
		String row = "货值,库存金额,货值,,供应链,存货";
		for (var bad : List.of(termSheet(""), termSheet(row + ",多列"), termSheet(row).replace("业务域", "术语"), termSheet(row).replace("同义词", "备注"),
			termSheet(row).replace("业务对象", "备注"), termSheet((row + "\n").repeat(49)), "x".repeat(262145))) {
			api(url, new VocabularyImport.Request(emptyBook(), bad, null), 422);
		}
	}

	@Test
	void termImportGuards() throws Exception {
		var id = vocabularySource();
		var url = termPath(id);
		var file = termSheet("货值,库存金额,货值,,供应链,存货");
		var data = new VocabularyImport.Request(emptyBook(), file, null);
		uid = 4;
		api(url, data, 403);
		uid = 2001;
		api(url, new VocabularyImport.Request(new Vocabulary.Form(2, "", List.of(), "", "", ""), file, null), 409);
		api("/definitions?dataset=" + id + "&action=draft", emptyBook());
		api(url, data, 409);
	}

	@Test
	void termImportConditions() throws Exception {
		var id = vocabularySource();
		String row = "沪仓货值,库存金额,重点货值,,供应链,库存";
		var header = termSheet("").stripTrailing() + ",条件字段1,条件值1,条件字段2,条件值2\n";
		for (var tail : List.of(",仓库,,档位,重点", ",,,档位,重点", ",仓库,杭州,档位,重点", ",仓库,上海,仓库,上海")) {
			var result = api(termPath(id), new VocabularyImport.Request(emptyBook(), header + row + tail, null));
			assertFalse(result.at("/lines/0/issue").asString().isBlank());
			assertTrue(result.path("terms").isEmpty());
		}
		var result = api(termPath(id), new VocabularyImport.Request(emptyBook(), header + row + ",仓库,上海,档位,重点", null));
		var preview = api("/definitions/preview?dataset=" + id,
			Map.of("version", 1, "terms", result.path("terms"), "question", "沪仓货值", "base", "", "stamp", "", "revision", ""));
		assertEquals("58", preview.at("/answer/total").asString());
	}

	private Vocabulary.Term regional(List<String> values) {
		return new Vocabulary.Term("华东常规货值", List.of("两仓普通金额"), "供应链", "库存", "两仓普通批次", "库存金额", new Definitions.Condition("仓库", "上海", values),
			List.of(new Definitions.Condition("档位", "普通")));
	}

	@Test
	void termValuesFlow() throws Exception {
		String route = bookRoute();
		String id = route.substring("?dataset=".length());
		var term = regional(List.of("杭州"));
		var book = releaseBook(route, "", term);
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "", "", "", book, "");
		String turn = nextTurn(pick, "两仓普通金额", null, "49");
		var choices = api("/ask", Map.of("dataset", pick, "mode", "choices", "parent", turn, "criteria", Map.of()));
		assertEquals("杭州", choices.at("/fixed/0/also/0").asString());
		assertEquals(2, choices.path("matched").asInt());
		assertEquals(2, choices.path("items").size());
		var sub = nextTurn(pick, "只看杭州", turn, "19");
		var kept = api("/ask", Map.of("dataset", pick, "mode", "choices", "parent", sub, "criteria", Map.of()));
		assertEquals(1, kept.path("matched").asInt());
		nextTurn(pick, "改按仓库分组", turn, "49");
		var card = new DatasetBoards.Input(turn, null, null, "常规", "card", 4, "");
		var view = api("/boards/render" + route, Map.of("dataset", pick, "widgets", List.of(card), "filters", Map.of("仓库", "杭州")));
		assertEquals("19", view.at("/widgets/0/answer/total").asString());
		api("/boards/render" + route, Map.of("dataset", pick, "widgets", List.of(card), "filters", Map.of("档位", "重点")), 422);
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of(), List.of()), "");
		uid = 4;
		var catalog = api("/catalog", null).toString();
		assertFalse(catalog.contains(term.name()) || catalog.contains("两仓普通金额") || catalog.contains("杭州"));
	}

	@Test
	void termValuesBounds() throws Exception {
		var route = bookRoute();
		String path = "/definitions/preview" + route;
		for (var values : List.of(List.of("上海"), List.of("杭州", "杭州"), List.of(" 杭州"), List.of(""), List.of("缺失"), java.util.Collections.nCopies(20, "杭州"),
			java.util.Arrays.asList("杭州", null))) {
			api(path, new Vocabulary.Form(1, "", List.of(regional(values)), "华东常规货值", "", ""), 422);
		}
		var form = new Vocabulary.Form(1, "", List.of(regional(List.of("杭州"))), "华东常规货值", "", "");
		String stamp = api(path, form).path("stamp").asString();
		api("/definitions" + route, new Vocabulary.Form(1, "", List.of(regional(null)), "华东常规货值", stamp, ""), 409);
		var before = api(path, new Vocabulary.Form(1, "", List.of(regional(List.of())), "华东常规货值", "", ""));
		assertFalse(before.at("/answer/hits/0/term/condition").has("also"));
		assertEquals("30", before.at("/answer/total").asString());
	}

	@Test
	void termValuesTransfer() throws Exception {
		var route = bookRoute();
		var term = regional(List.of("杭州"));
		var book = releaseBook(route, "", term);
		transferVersion(route, true);
		String path = "/definitions/preview" + route + "&scope=transfer";
		var mapping = Map.of("库存金额", "库存金额", "仓库", "库区", "档位", "档位");
		var ok = new VocabularyTransfer.Pick(term.name(), List.of("上海", "杭州", "普通"));
		var result = api(path, new VocabularyTransfer.Request(2, book, mapping, List.of(ok)));
		assertEquals("49", result.at("/examples/0/total").asString());
		assertEquals("杭州", result.at("/terms/0/condition/also/0").asString());
		var lost = new VocabularyTransfer.Pick(term.name(), List.of("上海", "普通"));
		api(path, new VocabularyTransfer.Request(2, book, mapping, List.of(lost)), 422);
		var repeat = new VocabularyTransfer.Pick(term.name(), List.of("上海", "上海", "普通"));
		assertTrue(api(path, new VocabularyTransfer.Request(2, book, mapping, List.of(repeat))).path("terms").isEmpty());
	}

	@Test
	void termValuesGroupCoverage() {
		var dimensions = List.of("仓库", "档位");
		var groups = new RowGroups(warehouseRows("user-4"), dimensions);
		var pair = regional(List.of("杭州"));
		assertTrue(groups.allows(List.of(pair.condition())));
		assertFalse(groups.allows(pair.conditions()));
		var grades = new Definitions.Condition("档位", "普通", List.of("重点"));
		assertFalse(groups.allows(List.of(pair.condition(), grades)));
		var all = new RowGroups(pairedRows("user-4", List.of(rowLimit("仓库", "上海")), List.of(List.of(rowLimit("仓库", "杭州")))), dimensions);
		assertTrue(all.allows(List.of(pair.condition(), grades)));
		assertFalse(all.allows(regional(List.of("杭州", "苏州")).conditions()));
	}

	@Test
	void termValuesImport() throws Exception {
		var id = vocabularySource();
		String header = termSheet("").stripTrailing() + ",条件字段1,条件值1,附加值1,条件字段2,条件值2\n";
		String row = "区域货值,库存金额,区域普通档,,供应链,库存,仓库,上海,杭州,档位,普通";
		var result = api(termPath(id), new VocabularyImport.Request(emptyBook(), header + row, null));
		assertEquals("杭州", result.at("/terms/0/condition/also/0").asString());
		for (var invalid : List.of("杭州;上海", "杭州；", "杭州;未知")) {
			var failure = api(termPath(id), new VocabularyImport.Request(emptyBook(), header + row.replace("杭州", invalid), null));
			assertTrue(failure.path("terms").isEmpty());
		}
	}

	@Test
	void termValuesPeriod() {
		var fixed = new Definitions.Condition("日期", "2026-12-01", List.of("2026-12-02", "2026-12-10"));
		var period = new DialogueFilter("日期", "2026-12-01", null, false, "2026-12-08");
		var result = BoardPeriod.intersect("统计", period, null, fixed);
		assertEquals(List.of("2026-12-01", "2026-12-02"), result.values().toList());
		assertTrue(result.within(fixed));
		assertFalse(new DialogueFilter("日期", "2026-12-20").within(fixed));
		assertFalse(new DialogueFilter("日期", "2026-12-01", List.of("2026-12-20"), false).within(fixed));
	}

	@Test
	void impactSameTotalAcrossWarehouses() throws Exception {
		var route = "?dataset=" + vocabularySource("0,19,上海,普通,12\n0,69,上海,重点,8\n0,19,杭州,普通,5");
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var base = releaseBook(route, "", combined("上海"));
		var terms = List.of(combined("杭州"));
		var question = "按仓库和档位统计上海普通库存额";
		var q = new Vocabulary.Form(1, base, terms, question, "", "");
		var trial = api("/definitions/preview" + route, q);
		var report = trial.path("impact");
		assertEquals("0", report.path("delta").asString());
		assertTrue(report.path("sameAxes").asBoolean());
		assertEquals(4, report.path("changes").size());
		assertEquals("上海", report.at("/changes/0/axis/row").asString());
		assertFalse(report.at("/changes/0/after").isObject());
		assertEquals("19", report.at("/changes/0/before/value").asString());
		assertEquals("cell", report.at("/changes/1/axis/kind").asString());
		var pending = api("/definitions" + route, new Vocabulary.Form(1, base, terms, question, trial.path("stamp").asString(), ""));
		uid = 3;
		assertEquals(report, api("/definitions" + route, null).path("pendingImpact"));
		api("/definitions/review" + route, Map.of("id", pending.path("id").asString(), "version", 1, "approve", true, "reason", ""));
		assertFalse(api("/definitions" + route, null).has("pendingImpact"));
		uid = 2001;
		api("/definitions/preview" + route, q, 409);
	}

	@Test
	void impactNewAndIncompatibleQuestions() throws Exception {
		var route = bookRoute();
		var term = combined("上海");
		var endpoint = "/definitions/preview" + route;
		var first = api(endpoint, new Vocabulary.Form(1, "", List.of(term), term.name(), "", ""));
		assertTrue(first.at("/impact/error").isString());
		assertFalse(first.at("/impact/before").isObject());
		var base = releaseBook(route, "", term);
		var changed = new Vocabulary.Term(term.name(), List.of(), "仓储", "库存", "改为件数", "库存量", null);
		var next = api(endpoint, new Vocabulary.Form(1, base, List.of(changed), term.name(), "", ""));
		assertEquals("30", next.at("/impact/before/total").asString());
		assertEquals("25", next.at("/answer/total").asString());
		assertFalse(next.at("/impact/sameMeasure").asBoolean());
		assertFalse(next.at("/impact/delta").isString());
	}

	@Test
	void impactNullZeroAndPrecision() {
		var x = new Datasets.Answer("金额", "sum", "门店", "9007199254740993.99", 3,
			List.of(new Datasets.Row(null, null, 1), new Datasets.Row("空值", "9007199254740993.99", 2)), 1, List.of(), null, null);
		var y = new Datasets.Answer("金额", "sum", "门店", "9007199254740994", 4,
			List.of(new Datasets.Row("空值", "9007199254740994", 2), new Datasets.Row(null, "0", 2)), 1, List.of(), null, null);
		var report = VocabularyImpact.compare(2, x, y);
		assertEquals("0.01", report.delta());
		assertEquals(2, report.changes().size());
		assertNull(report.changes().get(0).delta());
		assertEquals("0", report.changes().get(0).after().value());
		assertEquals("0.01", report.changes().get(1).delta());
		var z = new Datasets.Answer("金额", "sum", "地区", "9007199254740994", 4, y.groups(), 1, List.of(), null, null);
		var report2 = VocabularyImpact.compare(2, x, z);
		assertFalse(report2.sameAxes());
		assertTrue(report2.changes().isEmpty());
	}

	@Test
	void vocabularyCompoundFlow() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var url = "?dataset=" + id;
		var term = combined("上海");
		var q = "上海普通库存额";
		var trial = api("/definitions/preview" + url, new Vocabulary.Form(1, "", List.of(term), q, "", ""));
		assertEquals("30", trial.at("/answer/total").asString());
		var stamp = trial.path("stamp").asString();
		api("/definitions" + url, new Vocabulary.Form(1, "", List.of(combined("杭州")), q, stamp, ""), 409);
		var pending = api("/definitions" + url, new Vocabulary.Form(1, "", List.of(term), q, stamp, ""));
		var book = pending.path("id").asString();
		uid = 3;
		assertFalse(api("/definitions" + url, null).has("options"));
		api("/definitions/review" + url, Map.of("id", book, "version", 1, "approve", true, "reason", ""));
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "", "", "", book, "");
		var turn = nextTurn(pick, q, null, "30");
		var locked = api("/ask", Map.of("dataset", pick, "mode", "choices", "parent", turn, "criteria", Map.of()));
		assertEquals(2, locked.path("fixed").size());
		assertEquals(0, locked.path("fields").size());
		assertEquals(1, locked.path("matched").asInt());
		api("/ask", Map.of("dataset", pick, "mode", "refine", "parent", turn, "criteria", Map.of("filters", List.of(new Definitions.Condition("仓库", "杭州")))),
			422);
		var adjust = new Datasets.Selection(id, 1, "库存金额", "sum", "档位", "", "", book, "");
		var trialChange = dialogue(adjust, "reframePreview", "", turn, 200);
		var revised = reframe(adjust, turn, trialChange.path("stamp").asString(), 200);
		assertEquals("30", revised.at("/answer/total").asString());
		assertEquals("普通", revised.at("/turn/intent/query/condition/value").asString());
		assertEquals("上海", revised.at("/turn/intent/query/hits/0/term/additional/0/value").asString());
		dialogue(new Datasets.Selection(id, 1, "库存量", "sum", "", "", "", book, ""), "reframePreview", "", turn, 422);
		var by = nextTurn(pick, "改按档位分组", turn, "30");
		nextTurn(pick, "取消分组", by, "30");
		nextTurn(pick, "改看库存金额", turn, "107");
		dialogue(pick, "dialog", "只看杭州", turn, 422);
		api("/ask", Map.of("text", q, "dataset", new Datasets.Selection(id, 1, "", "", "", "仓库", "杭州", book)), 422);
		uid = 2001;
		var restricted = scopeRule("user-4", true, List.of("杭州"), List.of(), List.of());
		grantScope(id, restricted, "");
		uid = 4;
		assertFalse(api("/catalog", null).toString().contains(term.name()));
	}

	@Test
	void vocabularyCompoundValidation() throws Exception {
		var id = vocabularySource();
		var opts = api("/definitions?dataset=" + id, null).at("/options/仓库");
		assertEquals(2, opts.size());
		var t = combined("上海");
		var first = new Definitions.Condition("档位", "重点");
		var impossible = new Definitions.Condition("仓库", "杭州");
		var none = new Definitions.Condition("仓库", "不存在");
		var numeric = new Definitions.Condition("库存量", "12");
		for (var extra : List.of(List.of(first), List.of(impossible), List.of(none), List.of(numeric), List.of(first, first, first, first))) {
			var bad = new Vocabulary.Term(t.name(), t.aliases(), t.domain(), t.objectName(), t.description(), t.field(), first, extra);
			api("/definitions/preview?dataset=" + id, new Vocabulary.Form(1, "", List.of(bad), t.name(), "", ""), 422);
		}
		var legacy = new Vocabulary.Term(t.name(), t.aliases(), t.domain(), t.objectName(), t.description(), t.field(), t.condition());
		assertFalse(db.json.writeValueAsString(legacy).contains("additional"));
		var book = new Vocabulary.Book("x", 1, List.of(legacy, t));
		var h = db.need(0, Datasets.HEAD, id, Datasets.Head.class);
		var actor = new Access.Actor(0, 4, 13, java.util.Set.of("askdata:query:run"),
			new Access.Policy("user-4", true, Access.REGIONS, Access.METRICS, true, 0), "v1");
		for (var rule : List.of(scopeRule("user-4", true, List.of(), List.of("仓库"), List.of()),
			scopeRule("user-4", true, List.of(), List.of(), List.of("仓库")))) {
			db.put(0, DatasetScope.KIND, id, 2001, new DatasetScope.State(1, "abc", List.of(rule)));
			assertEquals(List.of(legacy), DatasetScope.require(db, actor, h).filter(book).terms());
		}
	}

	private Vocabulary.Term guided(String owner, String question, String counterexample) {
		return new Vocabulary.Term("货值", List.of("库存价值"), "供应链", "存货", "全部库存", "库存金额", null, null, new Vocabulary.Guide(owner, question, counterexample));
	}

	@Test
	void termGuideCheck() throws Exception {
		var route = bookRoute();
		var guide = guided("仓储组", "按库房统计库存价值", "只关心件数时请查库存量");
		var dim = new Vocabulary.Term("库房", List.of(), "仓储", "库房", "库存所在仓库", "仓库", null);
		var form = new Vocabulary.Form(1, "", List.of(dim, guide), "按库房统计记录数", "", "");
		var trial = api("/definitions/preview" + route, form);
		assertEquals("3", trial.at("/examples/0/total").asString());
		assertEquals("107", trial.at("/examples/1/total").asString());
		assertEquals("仓库", trial.at("/examples/1/group").asString());
		assertEquals(3, trial.at("/examples/1/rows").asInt());
		assertEquals("库存价值", trial.at("/examples/1/word").asString());
		var token = trial.path("stamp").asString();
		var changed = guided("运营组", guide.guide().question(), guide.guide().counterexample());
		api("/definitions" + route, new Vocabulary.Form(1, "", List.of(dim, changed), form.question(), token, ""), 409);
		var ticket = api("/definitions" + route, new Vocabulary.Form(1, "", form.terms(), form.question(), token, ""));
		assertEquals(trial.path("examples"), ticket.path("examples"));
		uid = 3;
		assertEquals(ticket.path("examples"), api("/definitions" + route, null).at("/pending/examples"));
		api("/definitions/review" + route, Map.of("id", ticket.path("id").asString(), "version", 1, "approve", true, "reason", ""));
		assertEquals("仓储组", api("/catalog", null).at("/datasets/0/vocabulary/terms/1/guide/owner").asString());
	}

	@Test
	void termGuideReject() throws Exception {
		var route = bookRoute();
		for (var term : List.of(guided("", "货值", "件数"), guided("仓储组", "库存金额", "件数"), guided("仓储组", "货值", "货值"), guided("组织".repeat(20), "货值", "件数"),
			guided("仓储组", "货值昨天", "件数"), guided("仓储组", "货值", "件数\n数量"))) {
			api("/definitions/preview" + route, new Vocabulary.Form(1, "", List.of(term), "货值", "", ""), 422);
		}
		var draft = api("/definitions" + route + "&action=draft", new Vocabulary.Form(1, "", List.of(guided("仓储组", "", "")), "", "", ""));
		assertEquals("仓储组", draft.at("/form/terms/0/guide/owner").asString());
	}

	@Test
	void termGuideImport() throws Exception {
		var path = termPath(vocabularySource());
		var original = guided("仓储组", "库存价值", "件数");
		var form = new Vocabulary.Form(1, "", List.of(original), "", "", "");
		var old = api(path, new VocabularyImport.Request(form, termSheet("货值,库存金额,全部货物金额,库存价值,供应链,存货"), List.of(2)));
		assertEquals("仓储组", old.at("/terms/0/guide/owner").asString());
		var file = "术语,绑定字段,业务释义,同义词,业务域,业务对象,负责人,示例问法,反例\n货值,库存金额,全部货物金额,库存价值,供应链,存货,";
		var updated = api(path, new VocabularyImport.Request(form, file + "运营组,按仓库统计货值,件数", List.of(2)));
		assertEquals("运营组", updated.at("/terms/0/guide/owner").asString());
		var cleared = api(path, new VocabularyImport.Request(form, file + ",,", List.of(2)));
		assertFalse(cleared.at("/terms/0").has("guide"));
		api(path, new VocabularyImport.Request(form, file.replace("反例", "反例说明") + ",,", null), 422);
		api(path, new VocabularyImport.Request(form, file.replace(",反例", "") + ",", null), 422);
		var wrong = api(path, new VocabularyImport.Request(form, file + "运营组,库存金额,件数", List.of(2)));
		assertTrue(wrong.path("problem").asString().contains("货值"));
	}

	@Test
	void termGuideLimited() throws Exception {
		var route = bookRoute();
		var id = route.substring("?dataset=".length());
		var book = releaseBook(route, "", guided("仓储组", "按仓库统计库存价值", "勿用来核对数量"));
		var pick = new Datasets.Selection(id, 1, "库存金额", "sum", "", "", "", book, "");
		var before = dialogue(pick, "dialog", "货值", null, 200);
		assertFalse(before.toString().contains("仓储组"));
		assertFalse(dialogue(pick, "history", "", null, 200).toString().contains("勿用来核对数量"));
		grantScope(id, scopeRule("user-4", true, List.of("上海"), List.of(), List.of("仓库")), "");
		uid = 4;
		var choice = api("/catalog", null).at("/datasets/0");
		assertEquals("货值", choice.at("/vocabulary/terms/0/name").asString());
		assertFalse(choice.toString().contains("仓储组"));
		var limited = new Datasets.Selection(id, 1, "库存金额", "sum", "", "", "", book, "", choice.path("scope").asString());
		nextTurn(limited, "货值", null, "88");
		var readonly = api("/definitions" + route, null);
		assertFalse(readonly.path("edit").asBoolean());
		assertEquals("货值", readonly.at("/live/terms/0/name").asString());
		assertFalse(readonly.at("/live/terms/0").has("guide"));
		assertFalse(readonly.has("history"));
	}

	@Test
	void vocabularyLifecycle() throws Exception {
		var id = vocabularySource();
		db.put(0, "policy", "org-13", uid, new Access.Policy("org-13", true, Access.REGIONS, Access.METRICS, true, 0));
		var depot = new Vocabulary.Term("库房", List.of(), "供应链", "库房", "库存所在仓库", "仓库", null);
		var price = new Vocabulary.Term("货值", List.of(), "供应链", "库存", "全部库存", "库存金额", null);
		var high = new Vocabulary.Term("重点货值", List.of("高值库存"), "供应链", "库存", "重点档位", "库存金额", new Definitions.Condition("档位", "重点"));
		String q = "按库房统计高值库存";
		String route = "?dataset=" + id;
		String base = "/definitions" + route;
		String preview = "/definitions/preview" + route;
		String review = "/definitions/review" + route;
		var form = new java.util.HashMap<String, Object>();
		form.putAll(Map.of("version", 1, "base", "", "terms", List.of(depot, price, high), "revision", "", "question", q));
		var draft = api(base + "&action=draft", form);
		api(preview, form, 409);
		form.put("revision", draft.path("id").asString());
		var trial = api(preview, form);
		assertEquals("58", trial.at("/answer/total").asString());
		form.put("stamp", trial.path("stamp").asString());
		form.put("question", "按库房统计货值");
		api(base, form, 409);
		form.put("question", q);
		uid = 3;
		assertFalse(api(base, null).hasNonNull("draft"));
		api(preview, form, 403);
		uid = 2001;
		var pending = api(base, form);
		var verdict = Map.of("id", pending.path("id").asString(), "version", 1, "approve", true, "reason", "");
		api(review, verdict, 403);
		uid = 99;
		api(base, null, 403);
		api(review, verdict, 403);
		uid = 3;
		assertFalse(api("/catalog", null).toString().contains("高值库存"));
		api(review, verdict);
		api(review, verdict, 409);
		uid = 4;
		String book = api("/catalog", null).at("/datasets/0/vocabulary/id").asString();
		assertEquals(verdict.get("id"), book);
		var pick = new Datasets.Selection(id, 1, "", "", "", "", "", book);
		var old = new Datasets.Selection(id, 1, "", "", "", "", "", "");
		api("/ask", Map.of("text", q, "dataset", old), 409);
		var answer = api("/ask", Map.of("text", q, "dataset", pick));
		assertEquals("58", answer.path("total").asString());
		assertEquals(2, answer.path("hits").size());
		assertEquals("107", api("/ask", Map.of("text", "按库房统计货值", "dataset", pick)).path("total").asString());
		assertEquals("58", api("/ask", Map.of("text", "最高重点货值", "dataset", pick)).path("total").asString());
		api("/ask", Map.of("text", "按库房统计货值昨天", "dataset", pick), 422);
		api("/ask", Map.of("text", q, "dataset", new Datasets.Selection(id, 1, "", "", "", "档位", "普通", book)), 422);
		assertEquals(0, api("/ask", Map.of("text", q, "dataset", new Datasets.Selection(id, 1, "", "", "", "仓库", "杭州", book))).path("rows").asInt());
	}

	@Test
	void vocabularyDomainPaths() throws Exception {
		String route = "?dataset=" + vocabularySource();
		String preview = "/definitions/preview" + route;
		for (String domain : List.of("供应链/", "/库存", "运营//计价", "运营/ 仓储", "运营/仓储/库存/计价", "仓\t储", "域".repeat(25))) {
			var bad = new Vocabulary.Term("货值", List.of(), domain, "库存", "全部库存", "库存金额", null);
			var invalid = new Vocabulary.Form(1, "", List.of(bad), "货值", "", "");
			api(preview, invalid, 422);
		}
		var limit = "仓".repeat(24);
		var before = new Vocabulary.Term("货值", List.of(), String.join("/", limit, limit, limit), "库存", "全部库存", "库存金额", null);
		var after = new Vocabulary.Term("货值", List.of(), "运营/库存/计价", "库存", "全部库存", "库存金额", null);
		var trial = api(preview, new Vocabulary.Form(1, "", List.of(before), "货值", "", ""));
		api("/definitions" + route, new Vocabulary.Form(1, "", List.of(after), "货值", trial.path("stamp").asString(), ""), 409);
		assertEquals(trial.at("/answer/total"), api(preview, new Vocabulary.Form(1, "", List.of(after), "货值", "", "")).at("/answer/total"));
	}

	@Test
	void vocabularyConstraints() throws Exception {
		String id = vocabularySource();
		String preview = "/definitions/preview?dataset=" + id;
		for (String word : List.of("合计", "记录数", "仓库", "不 合法")) {
			var term = new Vocabulary.Term("货值", List.of(word), "供应链", "库存", "全部库存", "库存金额", null);
			api(preview, new Vocabulary.Form(1, "", List.of(term), "货值", "", ""), 422);
		}
		for (var term : List.of(new Vocabulary.Term("货值", List.of(), "供应链", "库存", "含义", "单价", null),
			new Vocabulary.Term("货值", List.of(), "供应链", "库存", "含义", "库存金额", new Definitions.Condition("档位", "无效")),
			new Vocabulary.Term("货值", List.of(), "供应链", "库存", "含义", "仓库", new Definitions.Condition("档位", "普通")))) {
			api(preview, new Vocabulary.Form(1, "", List.of(term), "货值", "", ""), 422);
		}
	}

	@Test
	void generalFormulaLifecycle() throws Exception {
		String src = source();
		var fields = List.of(new DatasetModel.Field(false, "qty", "库存量", "number", "sum", src),
			new DatasetModel.Field(false, "price", "单价", "input", "sum", src), new DatasetModel.Field(false, "code", "编码", "input", "sum", src));
		var formulas = List.of(new CalculatedRows.Calculation("库存金额", "number", "sum", "ROUND([库存量] * NUMBER(REPLACE([单价], '元', '')), 2)", "内部口径"),
			new CalculatedRows.Calculation("货值档", "text", "sum", "IF([库存金额] >= 40, '重点', '普通')", ""),
			new CalculatedRows.Calculation("库区", "text", "sum", "UPPER(TRIM([编码]))", ""));
		var spec = new DatasetModel.Spec(null, 0, "计价", new DatasetModel.Relation(src, 1, "tenant", false, ""), null, true, fields, List.of(), List.of(),
			formulas);
		var input = new java.util.HashMap<String, Object>();
		input.put("spec", spec);
		String file = "tenant,qty,price,code\n0,12,2.50元,east\n0,8,7.25元, EAST \n0,5,3.80元,west";
		input.put("files", Map.of(src, file));
		var preview = api("/datasets/validate", Map.of("dataset", input));
		assertEquals("107", new java.math.BigDecimal(preview.at("/summary/totals/1/sum").asString()).stripTrailingZeros().toPlainString());
		assertEquals(4, preview.at("/summary/blanks").size());
		assertFalse(preview.toString().contains("EAST"));
		input.put("digest", preview.path("digest").asString());
		input.put("rows", 3);
		input.put("total", "25");
		input.put("calculatedTotal", "106");
		var body = Map.of("dataset", input, "rollback", false);
		api("/datasets/publish", body, 422);
		input.put("calculatedTotal", "107");
		input.put("files", Map.of(src, file.replace("2.50", "2.60")));
		api("/datasets/publish", body, 409);
		input.put("files", Map.of(src, file));
		String id = api("/datasets/publish", body).path("id").asString();
		var catalog = api("/catalog", null).at("/datasets/0");
		assertEquals(4, catalog.path("fields").size());
		for (String hidden : List.of("单价", "编码", "内部口径", "ROUND", "price", "2.50元")) {
			assertFalse(catalog.toString().contains(hidden));
		}
		var query = new Datasets.Selection(id, 1, "库存金额", "sum", "库区", "", "");
		var answer = api("/ask", Map.of("dataset", query, "text", "按库区统计库存金额"));
		assertEquals("107", answer.path("total").asString());
		assertEquals("88", answer.at("/groups/0/value").asString());
		api("/ask", Map.of("dataset", query, "text", "库存金额库存量"), 422);
		assertEquals("58", api("/ask", Map.of("dataset", new Datasets.Selection(id, 1, "库存金额", "sum", "库区", "货值档", "重点"))).path("total").asString());
		assertFalse(db.all(0, "datasetValues", DatasetModel.Snapshot.class).toString().contains("2.50元"));
	}

	@Test
	void generalFormulaEvaluation() {
		var symbols = Map.of("数量", RowFormula.Kind.NUMBER, "日期", RowFormula.Kind.TEXT, "空", RowFormula.Kind.NUMBER);
		var ctx = new RowFormula.Context("测试", 9, Map.of("数量", new java.math.BigDecimal("2"), "日期", "2026-12-15"));
		var numbers = Map.of("ROUND(-[数量] * (1 + 0.005), 2)", "-2.01", "IF([数量] = 2, ABS(-[数量]), 1/0)", "2", "COALESCE([空], [数量])", "2",
			"IF(ISBLANK([空]), [数量] + 3 * 2, 0)", "8", "ROUND([数量]/3, 2)", "0.67");
		numbers.forEach(
			(formula, expected) -> assertEquals(expected, new RowFormula("测试", formula, symbols).compile(RowFormula.Kind.NUMBER).root().value(ctx).toString()));
		assertNull(new RowFormula("测试", "[空]+1", symbols).compile(RowFormula.Kind.NUMBER).root().value(ctx));
		assertEquals("2026-12a", new RowFormula("测试", "CONCAT(MONTH([日期]), LOWER('A'))", symbols).compile(RowFormula.Kind.TEXT).root().value(ctx));
		assertEquals("2026", new RowFormula("测试", "YEAR([日期])", symbols).compile(RowFormula.Kind.TEXT).root().value(ctx));
		for (String formula : List.of("[数量]/0", "ROUND([数量], -1)", "NUMBER([日期])")) {
			var expr = new RowFormula("测试", formula, symbols).compile(RowFormula.Kind.NUMBER);
			var problem = assertThrows(ResponseStatusException.class, () -> expr.root().value(ctx));
			assertTrue(problem.getReason().contains("主表第 9 行"));
			assertFalse(problem.getReason().contains("2026-12-15"));
		}
	}

	@Test
	void generalFormulaInvalid() {
		for (String formula : List.of("[自己]", "[数量] + [未启用]", "[数量] /", "[数量];SELECT 1", "SUM([数量])", "[数量] = 2", "[数量] + '7'", "[数量] + (1", "IF([数量],1,0)",
			"[数量] + 1.2.2", "[数量] + '", "[数量] + ROUND(1)", "(".repeat(25) + "[数量]" + ")".repeat(25))) {
			var parser = new RowFormula("自己", formula, Map.of("数量", RowFormula.Kind.NUMBER));
			var problem = assertThrows(ResponseStatusException.class, () -> parser.compile(RowFormula.Kind.NUMBER));
			assertTrue(problem.getReason().contains("个字符"));
		}
	}

	@Test
	void generalBranchAndChain() throws Exception {
		String main = source();
		String depot = source();
		String product = source();
		String brand = source();
		var m = new DatasetModel.Relation(main, 1, "tenant", false, "");
		var d = new DatasetModel.Relation(depot, 1, "tenant", false, "");
		var p = new DatasetModel.Relation(product, 1, "tenant", false, "");
		var b = new DatasetModel.Relation(brand, 1, "tenant", false, "");
		var depots = new DatasetRelations.Link(main, d, List.of(new DatasetRelations.Pair("warehouse", "id")), true);
		var products = new DatasetRelations.Link(main, p, List.of(new DatasetRelations.Pair("sku", "sku"), new DatasetRelations.Pair("rev", "rev")), false);
		var brands = new DatasetRelations.Link(product, b, List.of(new DatasetRelations.Pair("brand", "id")), true);
		var fields = List.of(new DatasetModel.Field(true, "name", "仓库", "text", "", depot), new DatasetModel.Field(true, "name", "品牌", "text", "", brand),
			new DatasetModel.Field(false, "qty", "件数", "number", "sum", main));
		var spec = new DatasetModel.Spec(null, 0, "库存", m, null, true, fields, List.of(), List.of(depots, products, brands));
		var files = new java.util.HashMap<String, String>();
		files.put(main, "tenant,warehouse,sku,rev,qty\n0,01,X,1,12\n0,01,X,2,8\n0,02,Z,2,5");
		files.put(depot, "tenant,id,name\n0,01,上海\n0,02,杭州");
		String details = "tenant,sku,rev,brand\n0,X,1,A\n0,X,2,B";
		files.put(product, details);
		files.put(brand, "tenant,id,name\n0,A,甲\n0,B,乙");
		var input = new java.util.HashMap<String, Object>();
		input.put("spec", spec);
		input.put("files", files);
		var body = Map.of("dataset", input, "rollback", false);
		String path = "/datasets/validate";
		var preview = api(path, Map.of("dataset", input));
		assertEquals(2, preview.at("/summary/matched").asInt());
		assertEquals(3, preview.at("/summary/matches/0/matched").asInt());
		assertEquals(1, preview.at("/summary/matches/1/missing").asInt());
		assertEquals(1, preview.at("/summary/matches/2/upstream").asInt());
		assertEquals("25", preview.at("/summary/totals/0/sum").asString());
		files.put("unknown", "x");
		api(path, Map.of("dataset", input), 422);
		files.remove("unknown");
		for (String bad : List.of(details + "\n0,X,1,B", details + "\n1,Y,1,B", details + "\n0,Y,,B", details.replace(",A", ",C"))) {
			files.put(product, bad);
			api(path, Map.of("dataset", input), 422);
		}
		files.put(product, details);
		input.put("rows", 3);
		input.put("total", "25");
		input.put("digest", preview.path("digest").asString());
		files.put(brand, "tenant,id,name\n0,A,甲\n0,B,丙");
		api("/datasets/publish", body, 409);
		files.put(brand, "tenant,id,name\n0,A,甲\n0,B,乙");
		var head = api("/datasets/publish", body);
		var selection = new Datasets.Selection(head.path("id").asString(), 1, "件数", "sum", "仓库", "品牌", "乙");
		assertEquals("8", api("/ask", Map.of("dataset", selection)).path("total").asString());
		for (String id : files.keySet()) {
			api("/sources", new SourceController.Change("delete", id, null, null, null, false, 0), 409);
		}
		assertFalse(db.all(0, "datasetHead", Datasets.Head.class).toString().contains("tenant,sku"));
	}

	@Test
	void generalInvalidGraph() {
		var m = new DatasetModel.Relation("m", 1, "tenant", false, "");
		var d = new DatasetModel.Relation("d", 1, "tenant", false, "");
		var pair = new DatasetRelations.Pair("key", "key");
		var link = new DatasetRelations.Link("m", d, List.of(pair), true);
		var fields = List.of(new DatasetModel.Field(false, "qty", "件数", "number", "sum", "m"));
		for (var links : List.of(List.of(link, link), List.of(new DatasetRelations.Link("d", d, List.of(pair), true)),
			List.of(new DatasetRelations.Link("m", d, List.of(pair, pair), true)),
			List.of(new DatasetRelations.Link("m", d, List.of(new DatasetRelations.Pair("tenant", "key")), true)))) {
			var spec = new DatasetModel.Spec(null, 0, "测试", m, null, true, fields, List.of(), links);
			assertThrows(ResponseStatusException.class, () -> DatasetModel.validate(spec));
		}
		var invalid = new DatasetModel.Field(false, "qty", "件数", "number", "sum", "d");
		var spec = new DatasetModel.Spec(null, 0, "测试", m, null, true, List.of(invalid), List.of(), List.of(link));
		assertThrows(ResponseStatusException.class, () -> DatasetModel.validate(spec));
	}

	@Test
	void generalTenancyAndEmptyValues() {
		var rel = new DatasetModel.Relation("A", 1, "", true, "id");
		var spec = new DatasetModel.Spec(null, 0, "费用", rel, null, false, List.of(new DatasetModel.Field(false, "n", "费用", "number", "sum")), List.of());
		var sample = Connections.csv("id,n\n1,\n2,", true);
		var data = DatasetModel.build(0, spec, Map.of("A", sample));
		assertNull(data.summary().totals().get(0).result("sum"));
		assertThrows(ResponseStatusException.class, () -> DatasetModel.scope(0, sample, new DatasetModel.Relation("A", 1, "", false, "id")));
		for (String text : List.of("tenant_id,id,n\n1,1,22", "id,n\n1,abc", "id,n\n1,3e6")) {
			assertThrows(ResponseStatusException.class, () -> DatasetModel.build(0, spec, Map.of("A", Connections.csv(text, true))));
		}
		var zero = DatasetModel.build(0, spec, Map.of("A", Connections.csv("id,n\n1,-0.1\n2,0.1", true))).summary().totals().get(0);
		assertEquals("0", zero.result("sum"));
		assertEquals("-0.1", zero.result("min"));
		assertEquals("0.1", zero.result("max"));
	}

	@Test
	void mappingDraftCanResumeWithoutPublishing() throws Exception {
		String src = source();
		var form = new java.util.HashMap<String, Object>();
		form.put("id", src);
		form.put("revision", 1);
		form.put("action", "mapping");
		form.put("paused", false);
		form.put("intervalMinutes", 0);
		for (var invalid : List.of(Map.of("cents", "missing"), Map.of("cents", "tenant", "tenant", "tenant"), Map.of("wrong", "tenant"),
			Map.of("cents", "金额（元）"))) {
			form.put("draft", Map.of("file", csv.replace("cents", "金额（元）"), "mapping", invalid));
			api("/sources", form, 422);
		}
		form.put("draft", Map.of("file", csv, "mapping", Map.of("cents", "cents")));
		var draft = api("/sources", form);
		assertEquals(1, draft.path("mapping").size());
		assertEquals("文本", draft.at("/types/cents").asString());
		assertFalse(draft.has("file"));
		assertEquals(0, api("/sources", null).path("bindings").size());
		assertEquals(draft, api("/sources", null).at("/mappingDrafts/0"));
		api("/sources", form, 409);
		var mapping = new java.util.HashMap<String, String>();
		Connections.FIELDS.forEach(k -> mapping.put(k, k));
		form.put("draft", Map.of("file", csv, "mapping", mapping, "token", draft.path("token").asString()));
		api("/sources", form);
		assertEquals(1, api("/sources", null).at("/sources/0/revision").asInt());
		publish(src, "mapping");
		assertEquals(0, api("/sources", null).path("mappingDrafts").size());
		api("/sources", form, 409);
		form.put("draft", Map.of("file", csv, "mapping", Map.of("tenant", "tenant")));
		api("/sources", form);
		api("/sources", new SourceController.Change("save", src, "账本", "csv", "", true, 0, 1));
		assertEquals(0, api("/sources", null).path("mappingDrafts").size());
		api("/sources", form, 409);
		assertTrue(Connections.yuan("paid_yuan"));
		assertFalse(Connections.yuan("金额（分）"));
	}

	@Test
	void testWholeFileBeforeSaving() throws Exception {
		var result = api("/sources/test", new Input("csv", null, csv));
		assertEquals(8, result.path("rows").asInt());
		api("/sources/test", new Input("csv", null, "a,b"), 422);
		api("/sources/test", new Input("csv", null, "a,b\n1,2\n3"), 422);
		api("/sources/test", new Input("csv", null, "a\n" + "中".repeat(666667)), 422);
		assertEquals(0, api("/sources", null).path("sources").size());
	}

	@Test
	void sourcesAndRollback() throws Exception {
		api("/healthz", null);
		api("/sources", null);
		var input = new Input("csv", null, csv);
		api("/sources/test", input);
		assertEquals(8, api("/sources/metadata", input).size());
		var sample = api("/sources/preview", input);
		assertEquals(8, sample.path("count").asInt());
		assertFalse(sample.toString().contains("华北"));
		api("/sources/test", new Input("unknown", "v", null), 403);
		String draft = source();
		api("/sources", Map.of("action", "delete", "paused", false, "intervalMinutes", 0, "id", draft));
		String src = source();
		String first = publish(src, "b1");
		publish(src, "b2");
		api("/datasets/validate", new SourceController.Validate(src, csv.replace("cents", "lost"), "b3", Map.of(), CONTROL), 422);
		api("/sources", Map.of("action", "delete", "paused", false, "intervalMinutes", 0, "id", src), 409);
		assertEquals("b2", api("/sync-runs", null).path("active").path("batch").asString());
		api("/datasets/publish", Map.of("id", first, "rollback", true));
		assertEquals("b1", api("/sync-runs", null).path("active").path("batch").asString());
		api("/sources", new SourceController.Change("save", src, "账本", "csv", null, true, 0));
		api("/datasets/validate", new SourceController.Validate(src, csv, "b3", Map.of(), CONTROL), 422);
	}

	@Test
	void checks() {
		for (String bad : List.of(csv.replace("0,2,", "0,1,"), csv.replace("0,2,", "9,2,"), csv.replace("华东", "未知"), csv.replace("2026-12-13", "2026-12-14"),
			csv.replace("50000000", "1"), csv.replace("35000000", "-1"), csv.replace("cents", "missing"), csv.replace("收", "错"),
			csv.replace("50000000", "null"))) {
			assertThrows(ResponseStatusException.class, () -> Connections.validated(0, Connections.csv(bad, true), Map.of(), CONTROL));
		}
		assertThrows(ResponseStatusException.class, () -> Connections.csv("a,a", true));
		assertEquals(8, Connections.validated(0, Connections.csv(csv.replace("cents", "money"), true), Map.of("cents", "money"), CONTROL).size());
	}

	@Test
	void scope() {
		var p = new Policy("user-2", true, List.of("华东", "华北"), Access.METRICS, true, 1);
		var t = new Policy("org-3", true, List.of("华东"), List.of("net"), false, 3);
		var result = Access.resolve(p, t, false);
		assertEquals(List.of("华东"), result.regions());
		assertFalse(result.channel());
		assertEquals(3, result.minGroup());
		assertThrows(ResponseStatusException.class, () -> Access.resolve(null, null, false));
		assertThrows(ResponseStatusException.class, () -> Access.resolve(p, new Policy("org-3", false, t.regions(), t.metrics(), false, 1), false));
	}

	@Test
	void salesHistoryRebuildsOnlyVisibleBranches() throws Exception {
		String route = "/ask?recent=";
		publish(source(), "weekly");
		var first = api("/ask", Map.of("text", "净额按区域", "mode", "rule"));
		var east = api("/ask", Map.of("text", "只看华东", "parent", first.path("id").asString()));
		api("/ask", Map.of("text", "只看线上", "parent", east.path("id").asString()));
		var items = api(route + "list", Map.of()).path("items");
		assertEquals(3, items.size());
		assertFalse(items.toString().contains("只看"));
		assertFalse(items.toString().contains("35000000"));
		assertFalse(items.toString().contains("stamp"));
		var ref = Map.of("parent", items.at("/0/id").asString());
		api("/ask", Map.of("text", "按区域", "parent", ref.get("parent")), 409);
		db.db.update("DELETE FROM asset WHERE kind='context'");
		var resumed = api(route + "resume", ref);
		assertEquals(25000000, resumed.at("/total/current").asLong());
		assertEquals("history", resumed.path("parser").asString());
		assertEquals("notCalled", resumed.path("modelStatus").asString());
		assertEquals(3, resumed.path("trail").size());
		assertEquals(3, api(route + "list", Map.of()).path("items").size());
		var prev = Map.of("parent", items.at("/1/id").asString());
		var branch = api(route + "resume", prev);
		var next = api("/ask", Map.of("text", "只看线下", "parent", branch.path("id").asString()));
		assertEquals(10000000, next.at("/total/current").asLong());
		assertEquals(4, api(route + "list", Map.of()).path("items").size());
		api(route + "remove", prev);
		api(route + "resume", prev, 409);
		assertEquals(1, api(route + "resume", ref).path("trail").size());
		api(route + "clear", Map.of("text", "删除"), 422);
		api(route + "clear", Map.of());
		assertEquals(0, api(route + "list", Map.of()).path("items").size());
		api(route + "resume", ref, 409);
	}

	@Test
	void salesHistoryVerifiesOwnerPolicySnapshotAndExpiry() throws Exception {
		var src = source();
		publish(src, "one");
		var route = "/ask?recent=";
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		uid = 3;
		api("/ask", Map.of("text", "净额"));
		var id = api(route + "list", Map.of()).at("/items/0/id").asString();
		var ref = Map.of("parent", id);
		uid = 2001;
		assertEquals(0, api(route + "list", Map.of()).path("items").size());
		api(route + "resume", ref, 409);
		api(route + "remove", ref, 409);
		api(route + "clear", Map.of());
		uid = 3;
		api(route + "resume", ref);
		uid = 2001;
		api("/policies", new Policy("user-3", true, List.of("华东"), List.of("net"), false, 0));
		uid = 3;
		assertEquals(0, api(route + "list", Map.of()).path("items").size());
		api(route + "resume", ref, 409);
		uid = 2001;
		api("/ask", Map.of("text", "净额"));
		var previous = api(route + "list", Map.of()).at("/items/0/id").asString();
		publish(src, "two");
		assertEquals(0, api(route + "list", Map.of()).path("items").size());
		api(route + "resume", Map.of("parent", previous), 409);
		api("/ask", Map.of("text", "实收"));
		db.db.update("UPDATE asset SET modified=? WHERE kind='salesHistory'", java.sql.Timestamp.from(java.time.Instant.EPOCH));
		assertEquals(0, api(route + "list", Map.of()).path("items").size());
		web.getBean(Sales.class).clean();
		assertEquals(0, db.all(0, "salesHistory", SalesJournal.Entry.class).size());
	}

	@Test
	void salesHistoryExcludesRetiredMetric() throws Exception {
		publish(source(), "metric");
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		var term = new Definitions.Rule("loss", "销售", "退款率", List.of("退货比"), "流水", "cents", "退款除以实收", "refund", "ratio", "paid", null, null, null, null);
		approve(term);
		api("/ask", Map.of("text", "退款率"));
		var entry = api("/ask?recent=list", Map.of()).at("/items/0");
		assertTrue(entry.path("title").asString().contains("退款率"));
		var updated = new Definitions.Rule("loss", "销售", "退款率", List.of("退回比"), "流水", "cents", "新版退款口径", "refund", "ratio", "paid", null, null, null, null);
		approve(updated);
		assertEquals(0, api("/ask?recent=list", Map.of()).path("items").size());
		api("/ask?recent=resume", Map.of("parent", entry.path("id").asString()), 409);
	}

	JsonNode drill(JsonNode parent, String label, int status) throws Exception {
		return api("/ask",
			Map.of("parent", parent.path("id").asString(), "text", "退款金额按月", "mode", "model", "adjustment", Map.of("field", "drill", "value", label)), status);
	}

	@Test
	void chartDrillFollowsVerifiedGroupsAndBranches() throws Exception {
		var src = source();
		publish(src, "drill");
		var first = api("/ask", Map.of("text", "净额按区域"));
		assertEquals("channel", first.path("drillGroup").asString());
		drill(first, "华南", 422);
		drill(first, "华东 · 线上", 422);
		var east = drill(first, "华东", 200);
		assertEquals("channel", east.at("/plan/group").asString());
		assertEquals("华东", east.at("/plan/region").asString());
		assertEquals("net", east.at("/plan/metric").asString());
		assertEquals("drill", east.path("parser").asString());
		assertEquals("notCalled", east.path("modelStatus").asString());
		assertEquals(35000000, east.at("/total/current").asLong());
		var online = drill(east, "线上", 200);
		assertEquals("total", online.at("/plan/group").asString());
		assertEquals("华东", online.at("/plan/region").asString());
		assertEquals("线上", online.at("/plan/channel").asString());
		assertEquals(25000000, online.at("/total/current").asLong());
		assertFalse(online.has("drillGroup"));
		drill(online, "合计", 422);
		var ref = api("/ask?recent=list", Map.of()).at("/items/0/id").asString();
		var again = api("/ask?recent=resume", Map.of("parent", ref));
		assertEquals(online.path("plan"), again.path("plan"));
		assertEquals(3, again.path("trail").size());
		assertEquals(10000000, drill(east, "线下", 200).at("/total/current").asLong());
		var channels = api("/ask", Map.of("text", "净额按渠道"));
		var offline = drill(channels, "线下", 200);
		assertEquals("region", offline.at("/plan/group").asString());
		assertEquals(45000000, drill(offline, "华北", 200).at("/total/current").asLong());
		var cross = api("/ask", Map.of("text", "净额按区域和渠道"));
		drill(cross, "华北 · 线上", 422);
		assertEquals(online.path("plan"), drill(cross, "华东 · 线上", 200).path("plan"));
		var fixed = api("/ask", Map.of("text", "线下净额按区域"));
		assertEquals("total", fixed.path("drillGroup").asString());
		assertEquals(10000000, drill(fixed, "华东", 200).at("/total/current").asLong());
		var month = api("/ask", Map.of("text", "净额按月"));
		assertFalse(month.has("drillGroup"));
		drill(month, "2026-12", 422);
		publish(src, "changed");
		drill(first, "华东", 409);
	}

	@Test
	void chartDrillHonorsChannelAndPerGroupMinimum() throws Exception {
		publish(source(), "drill");
		var first = api("/ask", Map.of("text", "净额按区域"));
		api("/policies", new Policy("user-3", true, List.of("华东"), List.of("net"), false, 0));
		uid = 3;
		drill(first, "华东", 409);
		var own = api("/ask", Map.of("text", "净额按区域"));
		assertEquals("total", own.path("drillGroup").asString());
		drill(own, "华北", 422);
		assertEquals(35000000, drill(own, "华东", 200).at("/total/current").asLong());
		uid = 2001;
		api("/policies", new Policy("user-3", true, List.of("华东"), List.of("net"), true, 2));
		uid = 3;
		drill(own, "华东", 409);
		var restricted = api("/ask", Map.of("text", "净额按区域"));
		drill(restricted, "华东", 403);
		assertEquals(1, api("/ask?recent=list", Map.of()).path("items").size());
	}

	@Test
	void adjustAndReplay() throws Exception {
		publish(source(), "adjust");
		var original = api("/ask", Map.of("text", "华东线上净额按区域和渠道"));
		var token = original.path("id").asString();
		var replay = Map.of("parent", token, "text", "实收金额", "adjustment", Map.of("field", "replay"));
		assertEquals(original.path("plan"), api("/ask", replay).path("plan"));
		var filtered = api("/ask", Map.of("parent", token, "text", "全部渠道", "adjustment", Map.of("field", "channel", "value", "")));
		assertEquals("华东", filtered.at("/plan/region").asString());
		assertEquals(35000000, filtered.at("/total/current").asLong());
		assertEquals("both", filtered.at("/plan/group").asString());
		assertEquals("month",
			api("/ask", Map.of("parent", token, "text", "切换", "adjustment", Map.of("field", "group", "value", "month"))).at("/plan/group").asString());
		api("/ask", Map.of("text", "切换", "adjustment", Map.of("field", "replay")), 422);
		for (String key : List.of("metric", "group", "replay")) {
			api("/ask", Map.of("parent", token, "text", "切换", "adjustment", Map.of("field", key, "value", "paid")), 422);
		}
		api("/ask", Map.of("parent", token, "text", "切换", "adjustment", Map.of("field", "region", "value", "无效")), 403);
		publish(source(), "next");
		api("/ask", replay, 409);
	}

	@Test
	void boardSeriesAndFilters() throws Exception {
		publish(source(), "groups");
		var id = api("/ask", Map.of("text", "华东净额按区域")).path("id").asString();
		var original = Map.of("parent", id, "title", "重复标题", "chart", "bar");
		var first = api("/boards", original).path("id").asString();
		api("/boards", original);
		var next = Map.of("parent", id, "title", "更新标题", "chart", "line", "baseId", first);
		api("/boards", next);
		api("/boards", next, 409);
		var all = api("/boards", null);
		assertEquals(3, all.size());
		String family = "";
		for (var row : all) {
			if (first.equals(row.path("id").asString())) {
				family = row.path("series").asString();
				assertFalse(row.path("latest").asBoolean());
			}
		}
		assertEquals(64, family.length());
		for (var row : all) {
			if (!first.equals(row.path("id").asString())) {
				assertEquals(row.path("revision").asInt() == 2, family.equals(row.path("series").asString()));
			}
		}
		api("/boards/render", Map.of("id", first, "region", "华北"), 422);
		var resumed = api("/boards/render", Map.of("id", first, "region", "华东", "channel", "线上", "resume", true));
		assertEquals(25000000, resumed.at("/total/current").asLong());
		assertEquals(25000000, api("/ask", Map.of("parent", resumed.path("id").asString(), "text", "按区域")).at("/total/current").asLong());
	}

	@Test
	void queryAndShare() throws Exception {
		String src = source();
		publish(src, "b1");
		api("/catalog", null);
		assertEquals("clarify", api("/ask", Map.of("text", "上周销售额")).path("status").asString());
		var total = api("/ask", Map.of("text", "最近完整周净额按区域"));
		assertEquals(-20, total.at("/total/growth").asInt());
		assertEquals(80000000, total.at("/total/current").asLong());
		String token = total.path("id").asString();
		api("/feedback", Map.of("parent", token, "reason", "符合预期"));
		var east = api("/ask", Map.of("text", "只看华东", "parent", token));
		assertEquals(35000000, east.at("/total/current").asLong());
		assertEquals(25000000, api("/ask", Map.of("text", "只看线上", "parent", east.path("id").asString())).at("/total/current").asLong());
		var board = api("/boards", Map.of("parent", token, "title", "销售", "shared", true, "chart", "bar"));
		var boardId = board.path("id").asString();
		api("/boards/review", Map.of("id", boardId, "approve", true), 403);
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		uid = 3;
		api("/boards/review", Map.of("id", boardId, "approve", true));
		api("/boards/review", Map.of("id", boardId, "approve", true), 409);
		uid = 2001;
		api("/policies", new Policy("user-2", true, List.of("华东"), List.of("net"), false, 0));
		api("/policies", null);
		api("/audit", null);
		uid = 2;
		assertEquals(1, api("/catalog", null).path("active").size());
		api("/sources", null, 403);
		api("/sync-runs", null, 403);
		api("/boards", null);
		assertEquals(35000000, api("/boards/render", Map.of("id", boardId)).at("/total/current").asLong());
		var eastOnly = api("/boards/render", Map.of("id", boardId, "region", "华东", "resume", true));
		assertEquals("region", eastOnly.at("/plan/group").asString());
		var limited = api("/boards/render", Map.of("id", boardId, "region", "华东"));
		assertEquals(1, limited.at("/links/华东").size());
		assertFalse(limited.at("/links/华东").has("channel"));
		assertFalse(eastOnly.path("dimensions").toString().contains("channel"));
		api("/boards/render", Map.of("id", boardId, "channel", "线上"), 403);
		api("/boards/render", Map.of("id", boardId, "region", "华北"), 403);
		api("/ask", Map.of("text", "只看华东", "parent", token), 409);
		api("/ask", Map.of("text", "净额按渠道"), 403);
		api("/ask", Map.of("text", "实收"), 403);
		uid = 2001;
		publish(src, "b2");
		api("/ask", Map.of("text", "只看华东", "parent", token), 409);
		change = true;
		api("/ask", Map.of("text", "最近完整周净额"), 403);
	}

	@Test
	void legacyOriginCatalog() throws Exception {
		publish(source(), "legacy");
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		String id = approve(
			new Definitions.Rule("loss", "销售", "退款率", List.of("退货比"), "流水", "cents", "退款除以实收", "refund", "ratio", "paid", null, null, null, null));
		var current = db.need(0, "activeRule", "loss", Definitions.Version.class).origin();
		assertTrue(current.exact());
		var old = db.json.readTree(db.db.queryForObject("SELECT content FROM asset WHERE kind='activeRule' AND id='loss'", String.class));
		var origin = (tools.jackson.databind.node.ObjectNode) old.path("origin");
		origin.remove("snapshot");
		origin.remove("columns");
		origin.remove("exact");
		db.put(0, "activeRule", "loss", uid, old);
		origin.putNull("exact");
		db.put(0, "rule", id, uid, old);
		assertEquals("退款率", api("/catalog", null).at("/metrics/loss/0").asString());
		api("/definitions?workspace=true", null);
		assertEquals(11.11, api("/ask", Map.of("text", "退款率")).at("/total/current").asDouble(), 0.0001);
		var legacy = db.need(0, "rule", id, Definitions.Version.class).origin();
		assertFalse(legacy.exact());
		assertTrue(legacy.current(current));
		assertFalse(legacy.current(new Definitions.Origin(current.source(), current.batch(), "changed", current.column(), null, false, null)));
		assertFalse(current.current(legacy));
	}

	@Test
	void definitions() throws Exception {
		publish(source(), "b1");
		var rule = new Definitions.Rule("loss", "销售", "退款率", List.of("退货比"), "流水", "cents", "退款除以实收", "refund", "ratio", "paid", null, null, null, null);
		var draft = api("/definitions", rule);
		String id = draft.path("id").asString();
		api("/definitions/review", Map.of("id", id, "approve", true), 403);
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		uid = 3;
		api("/definitions/review", Map.of("id", id, "approve", true));
		api("/definitions", null);
		assertEquals(11.11, api("/ask", Map.of("text", "退款率")).at("/total/current").asDouble(), 0.0001);
		api("/definitions/review", Map.of("id", id, "approve", true), 409);
		assertThrows(ResponseStatusException.class,
			() -> Definitions.validate(new Definitions.Rule("a", "销售", "错误", List.of(), "流水", "cents", "循环", "a", "ratio", "paid", null, null, null, null)));
	}

	@Test
	void requestBoundaries() throws Exception {
		assertEquals(401, mvc.perform(get("/catalog")).andReturn().getResponse().getStatus());
		assertEquals(403, mvc.perform(post("/ask").contentType("application/json").content("{\"text\":\"净额\"}")).andReturn().getResponse().getStatus());
		api("/ask", Map.of("text", "净额", "tenant", 9), 400);
		assertEquals("month", Sales.parse("按月净额", null, List.of()).group());
		assertNull(Sales.parse("上月净额", null, List.of()));
		assertNull(Sales.parse("只看线上", null, List.of()));
		assertEquals("both", Sales.parse("净额按区域渠道", null, List.of()).group());
	}

	String approve(Object rule) throws Exception {
		var draft = api("/definitions", rule).path("id").asString();
		uid = 3;
		api("/definitions/review", Map.of("id", draft, "approve", true));
		uid = 2001;
		return draft;
	}

	@Test
	void privateDraftAndSnapshotLineage() throws Exception {
		var src = source();
		var first = publish(src, "sales1");
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		var term = new Definitions.Rule("cash", "财务/核算", "收款业绩", List.of("业绩"), "流水", "cents", "成功收款", "paid", "alias", null, null, "核算组", "上周业绩", "净额");
		String book = "/definitions?workspace=true";
		api("/definitions?action=draft", term);
		assertEquals(1, api(book, null).path("drafts").size());
		uid = 3;
		assertEquals(0, api(book, null).path("drafts").size());
		api("/definitions?action=discard", term);
		uid = 2001;
		assertEquals(1, api(book, null).path("drafts").size());
		String path = "/definitions?action=term&stamp=" + api("/definitions/preview", term).path("stamp").asString();
		for (String batch : List.of("sales1", "sales2")) {
			var candidate = api("/datasets/validate",
				new SourceController.Validate(src, csv.replace("cents", "money"), batch, Map.of("cents", "money"), CONTROL));
			api("/datasets/publish", Map.of("id", candidate.path("id").asString(), "rollback", false), batch.equals("sales1") ? 409 : 200);
		}
		api(path, term, 409);
		assertEquals("money", api("/definitions/preview", term).at("/origin/columns/cents").asString());
		api("/datasets/publish", Map.of("id", first, "rollback", true));
		var pending = api(path, term);
		assertEquals("cents", pending.at("/origin/columns/cents").asString());
		assertEquals(0, api(book, null).path("drafts").size());
		var review = Map.of("id", pending.path("id").asString(), "approve", true);
		api("/definitions/review", review, 403);
		uid = 3;
		api("/definitions/review", review);
		uid = 2001;
		api(path, term, 409);
		assertEquals("cash", api("/ask", Map.of("text", "业绩")).at("/plan/metric").asString());
	}

	private long auditRow(int tenant, long actor, String path, int status, long seconds) {
		var instant = java.time.Instant.parse("2026-12-14T16:00:00Z").plusSeconds(seconds);
		db.db.update("INSERT INTO audit(tenant,actor,action,outcome,policy,happened) VALUES(?,?,?,?,?,?)", tenant, actor, path, status, "x".repeat(64),
			java.sql.Timestamp.from(instant));
		return db.db.queryForObject("SELECT MAX(seq) FROM audit WHERE tenant=?", Long.class, tenant);
	}

	@Test
	void auditExact() throws Exception {
		String url = "/audit?page=true&summary=true&actor=70001&action=/boards/render&start=2026-12-15&end=2026-12-15";
		String path = "/boards/render";
		auditRow(0, 70001, path, 401, -1);
		auditRow(0, 70001, path, 401, 0);
		auditRow(0, 70001, path, 403, 60);
		auditRow(0, 70001, path, 409, 80);
		auditRow(0, 70001, path, 422, 90);
		auditRow(0, 70001, path, 200, 86399);
		auditRow(0, 70001, path, 200, 86400);
		auditRow(0, 700012, path, 403, 60);
		auditRow(0, 70001, path + "x", 403, 60);
		auditRow(10, 70001, path, 403, 60);
		var data = api(url + "&outcome=denied", null);
		assertEquals(5, data.at("/counts/all").asInt());
		assertEquals(1, data.at("/counts/success").asInt());
		assertEquals(2, data.at("/counts/denied").asInt());
		assertEquals(2, data.at("/counts/failed").asInt());
		assertEquals(2, data.path("items").size());
		assertEquals(403, data.at("/items/0/outcome").asInt());
		assertEquals(401, data.at("/items/1/outcome").asInt());
		assertEquals(0, api(url + "&q=_", null).path("items").size());
		assertEquals(2, api(url + "&outcome=failed", null).path("items").size());
	}

	@Test
	void auditContext() throws Exception {
		long actor = 9007199254740993L;
		auditRow(0, actor, "/catalog", 200, -301);
		auditRow(0, actor, "/catalog", 200, -300);
		long focus = auditRow(0, actor, "/ask", 403, 0);
		auditRow(0, actor + 1, "/ask", 401, 1);
		long foreign = auditRow(10, actor, "/ask", 401, 1);
		auditRow(0, actor, "/boards", 200, 300);
		auditRow(0, actor, "/boards", 409, 301);
		String url = "/audit?page=true&summary=true&action=/ask&actor=88&focus=";
		var result = api(url + focus, null);
		assertEquals(Long.toString(actor), result.at("/focus/actor").asString());
		assertEquals(3, result.path("items").size());
		assertEquals("/boards", result.at("/items/0/action").asString());
		assertEquals("/catalog", result.at("/items/2/action").asString());
		assertEquals(1, api(url + focus + "&outcome=denied&export=true", null).path("items").size());
		api(url + foreign, null, 409);
		api(url + focus + "&ceiling=" + (focus - 1), null, 409);
	}

	@Test
	void auditWindow() throws Exception {
		long first = auditRow(0, 70003, "/one", 200, 1);
		long next = auditRow(0, 70003, "/two", 403, 2);
		String url = "/audit?page=true&summary=true&limit=1&actor=70003";
		var data = api(url, null);
		assertTrue(data.path("more").asBoolean());
		assertEquals(Long.toString(next), data.at("/items/0/seq").asString());
		auditRow(0, 70003, "/three", 422, 3);
		String saved = url + "&ceiling=" + data.path("ceiling").asString();
		var previous = api(saved + "&before=" + next, null);
		assertEquals(Long.toString(first), previous.at("/items/0/seq").asString());
		assertFalse(previous.path("more").asBoolean());
		assertEquals(2, previous.at("/counts/all").asInt());
		assertEquals(2, api(saved + "&export=true", null).path("items").size());
		assertEquals(3, api(url, null).at("/counts/all").asInt());
		assertTrue(api("/audit?actor=70003", null).at("/0/actor").isNumber());
	}

	@Test
	@org.springframework.transaction.annotation.Transactional
	void auditWorkbook() throws Exception {
		db.db.update("INSERT INTO audit(tenant,actor,action,outcome,policy) SELECT 0,70004,'/ask',403,'拒绝' FROM SYSTEM_RANGE(1,5000)");
		String url = "/audit?page=true&actor=70004&export=true";
		assertEquals(5000, api(url, null).path("items").size());
		auditRow(0, 70004, "/ask", 403, 4);
		api(url, null, 422);
		var event = api("/audit?page=true&action=/audit/export&actor=2001", null).at("/items/0");
		assertEquals(422, event.path("outcome").asInt());
		assertFalse(event.toString().contains("70004"));
	}

	@Test
	void auditGuards() throws Exception {
		for (String invalid : List.of("start=2026-01-02&end=2026-01-01", "end=2026-02-29", "actor=1x", "actor=9223372036854775808", "ceiling=-1", "before=-1",
			"outcome=den", "limit=0", "limit=101", "export=true&before=8", "q=" + "a".repeat(101))) {
			api("/audit?page=true&" + invalid, null, 422);
		}
		change = true;
		calls = 0;
		api("/audit?page=true&export=true", null, 403);
	}

	@Test
	void governance() throws Exception {
		publish(source(), "b1");
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		var rule = new Definitions.Rule("online", "经营/收入", "电商净额", List.of("业绩"), "流水", "cents", "仅线上", "net", "alias", "net",
			new Definitions.Condition("channel", "线上"), "销售组", "线上", "线下");
		var second = new Definitions.Rule("cash", "财务", "到账", List.of("业绩"), "流水", "cents", "实收", "paid", "alias", "paid", null, null, null, null);
		assertEquals("cents", api("/definitions/preview", rule).at("/origin/column").asString());
		var first = approve(rule);
		approve(second);
		var choices = api("/ask", Map.of("text", "业绩按区域")).path("choices");
		assertEquals(2, choices.size());
		assertEquals("region", api("/ask", Map.of("text", choices.path(0).asString())).at("/plan/group").asString());
		api("/policies", new Policy("user-9", true, Access.REGIONS, List.of("net"), true, 0));
		uid = 9;
		assertEquals(1, api("/definitions", null).path("active").size());
		assertEquals("online", api("/ask", Map.of("text", "业绩")).at("/plan/metric").asString());
		uid = 2001;
		var linked = new Definitions.Rule("linked", "汇总", "网店业绩合计", List.of(), "流水", "cents", "网店", "online", "alias", "net", null, null, null, null);
		approve(linked);
		var pending = api("/definitions", rule).path("id").asString();
		assertEquals(2, api("/definitions/field", Map.of("id", first, "enabled", false)).size());
		api("/definitions", rule, 409);
		api("/definitions", linked, 409);
		api("/definitions/restore", Map.of("id", first), 409);
		uid = 3;
		api("/definitions/review", Map.of("id", pending, "approve", true), 409);
		api("/definitions/review", Map.of("id", pending, "approve", false));
		uid = 2001;
		api("/definitions/field", Map.of("id", first, "enabled", true));
		assertEquals(first, api("/definitions/restore", Map.of("id", first)).path("restoredFrom").asString());
	}

	@Test
	void permissionInspectionIsReadOnlyAndUsesStaffIdentity() throws Exception {
		var url = "/policies?action=inspect";
		var query = Map.of("subject", "user-20");
		api(url, query, 403);
		listUsers = true;
		api(url, Map.of("subject", "user-020"), 422);
		api(url, Map.of("subject", "user-30"), 422);
		api(url, Map.of("subject", "user-20", "region", "未知"), 422);
		api(url, Map.of("subject", "user-20", "metric", "unknown"), 422);
		var empty = api(url, query);
		assertEquals("尚未配置数据授权", empty.at("/restrictions/0").asString());
		assertTrue(empty.path("effective").isNull());
		assertFalse(empty.toString().contains("未授权联系方式"));
		var org = new Policy("org-51", true, List.of("华东"), List.of("net"), false, 2);
		api("/policies", org);
		var inherited = api(url, query);
		assertEquals("仅组织策略", inherited.path("reason").asString());
		assertTrue(inherited.path("personal").isNull());
		assertEquals(2, inherited.at("/effective/minGroup").asInt());
		assertEquals("org-51", api(url, Map.of("subject", "org-51")).at("/organization/subject").asString());
		var own = new Policy("user-20", true, List.of("华东", "华北"), List.of("net", "paid"), true, 3);
		api("/policies", own);
		var before = api("/policies?workspace=true", null);
		var test = api(url + "&counterpart=org-50", Map.of("subject", "user-20", "channel", true, "region", "华北", "metric", "paid"));
		assertEquals(3, test.path("restrictions").size());
		assertEquals("组织策略未开放华北", test.at("/restrictions/0").asString());
		assertEquals("org-51", test.at("/subject/primary").asString());
		assertEquals(3, test.at("/effective/minGroup").asInt());
		currentOrg = 50;
		var moved = api(url, query);
		assertEquals("仅个人策略", moved.path("reason").asString());
		assertEquals(2, moved.at("/effective/regions").size());
		assertEquals(before, api("/policies?workspace=true", null));
		listUsers = false;
		api(url, query, 403);
	}

	@Test
	void permissionInspectionExplainsBlockedAccess() throws Exception {
		listUsers = true;
		var url = "/policies?action=inspect";
		var query = Map.of("subject", "user-20");
		var org = new Policy("org-51", true, List.of("华东"), List.of("net"), false, 2);
		api("/policies", org);
		api("/policies", new Policy("user-20", true, List.of("华北"), List.of("paid"), true, 0));
		var denied = api(url, query);
		assertEquals(2, denied.path("restrictions").size());
		assertTrue(denied.path("effective").isNull());
		api("/policies", new Policy("user-20", false, org.regions(), org.metrics(), true, 0));
		assertEquals("个人策略已停用", api(url, query).at("/restrictions/0").asString());
		db.put(0, "policy", "user-20", uid, new Policy("user-20", true, org.regions(), org.metrics(), true, 0, null, java.time.Instant.EPOCH));
		assertEquals("个人策略已过期", api(url, query).at("/restrictions/0").asString());
	}

	@Test
	void globalPolicyFollowsPrimaryOrganization() throws Exception {
		var preview = "/policies?action=preview";
		var form = new Policy("user-20", true, List.of("华东", "华北"), List.of("net", "paid"), true, 0);
		var east = new Policy("org-51", true, List.of("华东"), List.of("net"), false, 3);
		var north = new Policy("org-50", true, List.of("华北"), List.of("net"), true, 1);
		String search = "/policies?action=subjects";
		var query = Map.of("kind", "user", "keyword", "同名");
		api(search, query, 403);
		var manual = api(preview, form);
		assertFalse(manual.at("/subject/verified").asBoolean());
		listUsers = true;
		assertTrue(api("/policies?workspace=true", null).path("people").asBoolean());
		assertEquals(4, api(search, query).path("items").size());
		assertEquals(2, api(search, Map.of("kind", "org", "keyword", "总")).path("items").size());
		api("/policies", new Policy("user-30", true, form.regions(), form.metrics(), true, 0), 422);
		api("/policies?action=apply&stamp=" + manual.path("stamp").asString(), form, 409);
		var first = api(preview, form);
		assertFalse(first.path("matched").asBoolean());
		assertTrue(first.at("/before/effective").isNull());
		api("/policies", east);
		api("/policies?action=apply&stamp=" + first.path("stamp").asString(), form, 409);
		api("/policies", north);
		String compare = "&counterpart=org-50";
		var result = api(preview + compare, form);
		assertTrue(result.path("matched").asBoolean());
		assertEquals("org-51", result.at("/subject/primary").asString());
		assertEquals("华东", result.at("/before/effective/regions/0").asString());
		assertEquals(1, result.at("/after/effective/regions").size());
		assertEquals("华东", result.at("/after/effective/regions/0").asString());
		assertEquals("华北", result.at("/decision/effective/regions/0").asString());
		assertFalse(result.at("/after/effective/channel").asBoolean());
		assertEquals(3, result.at("/after/effective/minGroup").asInt());
		String save = "/policies?action=apply" + compare + "&stamp=" + result.path("stamp").asString();
		currentOrg = 50;
		api(save, form, 409);
		currentOrg = 51;
		api("/policies", new Policy("org-51", false, east.regions(), east.metrics(), false, 3));
		assertTrue(api(preview, form).at("/after/effective").isNull());
		api("/policies", east);
		api(save, form, 409);
		api("/policies?action=apply&stamp=" + api(preview, form).path("stamp").asString(), form);
		api("/policies", new Policy("user-30", false, form.regions(), form.metrics(), false, 0));
	}

	@Test
	void effectivePolicyAndRevocation() throws Exception {
		publish(source(), "b1");
		var scope = new Policy("user-8", true, List.of("华东", "华北"), List.of("net", "paid"), true, 0);
		var org = new Policy("org-7", true, List.of("华东"), List.of("net"), false, 2);
		api("/policies", org);
		var simulation = api("/policies?action=preview&counterpart=org-7", scope);
		assertEquals("华东", simulation.at("/decision/effective/regions/0").asString());
		assertEquals(1, simulation.at("/decision/effective/regions").size());
		assertFalse(simulation.at("/decision/effective/channel").asBoolean());
		assertEquals(2, simulation.at("/decision/effective/minGroup").asInt());
		String save = "/policies?action=apply&counterpart=org-7&stamp=" + simulation.path("stamp").asString();
		api(save, scope);
		api(save, scope, 409);
		var directory = api("/policies?workspace=true", null);
		var base = directory.at("/heads/user-8").asString();
		assertEquals(2, directory.path("history").size());
		uid = 8;
		var parent = api("/ask", Map.of("text", "净额")).path("id").asString();
		api("/ask", Map.of("text", "华南净额"), 403);
		uid = 2001;
		assertEquals("8", api("/audit?page=true&q=ask&outcome=denied", null).at("/items/0/actor").asString());
		var off = new Policy("user-8", false, scope.regions(), scope.metrics(), true, 0);
		var preview = api("/policies?action=preview&base=" + base, off);
		assertTrue(preview.at("/decision/effective").isNull());
		api("/policies?action=apply&base=" + base + "&stamp=" + preview.path("stamp").asString(), off);
		uid = 8;
		api("/catalog", null, 403);
		uid = 2001;
		api("/policies", scope);
		api("/policies?action=preview&base=" + base, off, 409);
		uid = 8;
		api("/ask", Map.of("text", "按区域", "parent", parent), 409);
	}

	@Test
	void metricsRespectCommonDimensions() throws Exception {
		publish(source(), "b1");
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		var rate = new Definitions.Rule("rate", "财务", "退款率", List.of(), "流水", "cents", "退款除以收款", "refund", "ratio", "paid", null, "运营", null, null,
			List.of("region"));
		api("/definitions?action=metricDraft", rate);
		assertEquals(1, api("/definitions?workspace=true", null).path("metricDrafts").size());
		api("/definitions/preview?group=channel", rate, 422);
		var trial = api("/definitions/preview", rate);
		assertEquals(11.11, trial.at("/total/current").asDouble());
		assertEquals(10000000, trial.at("/components/0/current").asLong());
		assertEquals(90000000, trial.at("/components/1/current").asLong());
		api("/definitions?action=metric&stamp=wrong", rate, 409);
		var id = api("/definitions?action=metric&stamp=" + trial.path("stamp").asString(), rate).path("id").asString();
		assertEquals(0, api("/definitions?workspace=true", null).path("metricDrafts").size());
		uid = 3;
		api("/definitions/review", Map.of("id", id, "approve", true));
		var query = api("/ask", Map.of("text", "退款率按区域"));
		api("/ask", Map.of("text", "退款率按渠道"), 422);
		api("/ask", Map.of("text", "线上退款率"), 422);
		var byArea = api("/ask", Map.of("text", "退款率按区域"));
		assertEquals("total", byArea.path("drillGroup").asString());
		assertEquals("rate@1", drill(byArea, "华东", 200).path("version").asString());
		var board = api("/boards", Map.of("title", "财务", "chart", "bar", "parent", query.path("id").asString(), "shared", false));
		assertEquals("rate@1", api("/boards", null).at("/0/metrics/0").asString());
		api("/boards/render", Map.of("id", board.path("id").asString(), "channel", "线上"), 422);
		var reference = new Definitions.Rule("parent", "财务", "地区占比", List.of(), "流水", "cents", "地区", "rate", "reference", null, null, "运营", null, null,
			List.of("channel"));
		api("/definitions/preview", reference, 422);
		var total = new Definitions.Rule("totalrate", "财务", "整体占比", List.of(), "流水", "cents", "汇总", "rate", "reference", null, null, "运营", null, null,
			List.of());
		var result = api("/definitions/preview", total);
		assertEquals("%", result.path("unit").asString());
		assertEquals("total", result.at("/plan/group").asString());
	}

	@Test
	void compositeRules() throws Exception {
		publish(source(), "b1");
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		var ratio = new Definitions.Rule("ratio", "财务", "退货率", List.of(), "流水", "cents", "比值", "refund", "ratio", "paid", null, null, null, null);
		approve(ratio);
		var linked = new Definitions.Rule("linked", "财务", "售后率", List.of(), "流水", "cents", "引用", "ratio", "alias", "paid", null, null, null, null);
		approve(linked);
		assertEquals("%", api("/ask", Map.of("text", "售后率")).path("unit").asString());
		api("/definitions", new Definitions.Rule("ratio", "财务", "循环", List.of(), "流水", "cents", "循环", "linked", "alias", "paid", null, null, null, null), 422);
		api("/definitions", new Definitions.Rule("bad", "财务", "错误", List.of(), "流水", "cents", "相加", "linked", "add", "net", null, null, null, null), 422);
		assertEquals(0, api("/ask", Map.of("text", "华北退款金额")).at("/total/current").asLong());
		assertEquals(true, api("/ask", Map.of("text", "西南净额")).at("/total/current").isNull());
	}

	@Test
	void planner() throws Exception {
		publish(source(), "b1");
		assertEquals(90000000, api("/ask", Map.of("text", "数组进账")).at("/total/current").asLong());
		assertEquals(90000000, api("/ask", Map.of("text", "单行进账")).at("/total/current").asLong());
		assertEquals("invalid", api("/ask", Map.of("text", "两行进账")).path("modelStatus").asString());
		assertEquals("conflict", api("/ask", Map.of("text", "线上数组进账")).path("modelStatus").asString());
		assertEquals("invalid", api("/ask", Map.of("text", "错误输出")).path("modelStatus").asString());
		var answer = api("/ask", Map.of("text", "进账有多少"));
		assertEquals("model", answer.path("parser").asString());
		assertEquals(90000000, answer.at("/total/current").asLong());
		assertEquals("clarify", api("/ask", Map.of("text", "错误输出")).path("status").asString());
		assertEquals("ambiguous", api("/ask", Map.of("text", "按区域展示一下", "mode", "model")).path("modelStatus").asString());
		assertEquals("ambiguous", api("/ask", Map.of("text", "华北的数据呢", "mode", "model")).path("modelStatus").asString());
		assertEquals("conflict", api("/ask", Map.of("text", "华东进账有多少")).path("modelStatus").asString());
		assertFalse(Sales.consistent("线上收入", new Sales.Plan("paid", "total", null, "线下")));
		assertFalse(Sales.consistent("已退回的金额", new Sales.Plan("paid", "total", null, null)));
		assertEquals("conflict", api("/ask", Map.of("text", "冲突测试实收", "mode", "model")).path("modelStatus").asString());
		assertEquals("clarify", api("/ask", Map.of("text", "导出所有净额", "mode", "model")).path("status").asString());
		var month = api("/ask", Map.of("text", "按月", "parent", answer.path("id").asString()));
		assertEquals(2, month.path("rows").size());
		assertEquals("2026-11", month.at("/rows/0/label").asString());
		api("/policies", new Policy("user-9", true, Access.REGIONS, List.of("net"), true, 0));
		uid = 9;
		api("/ask", Map.of("text", "进账有多少"), 403);
	}

	@Test
	void domainPolicy() throws Exception {
		var team = new Policy("org-2", true, Access.REGIONS, Access.METRICS, true, 0, List.of("财务", "经营"), null);
		var user = new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0, List.of("经营/零售", "仓储"), null);
		assertEquals(List.of("经营/零售"), Access.resolve(user, team, false).domains());
		assertFalse(Access.includes(user.domains(), "经营/零售商"));
		var expired = new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0, null, java.time.Instant.EPOCH);
		assertThrows(ResponseStatusException.class, () -> Access.resolve(expired, team, false));
		api("/policies", expired, 422);
		api("/policies", user);
		uid = 3;
		api("/sources", null, 403);
	}

	@Test
	void timeoutClassification() {
		var client = new RemoteJson(db.json);
		var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + gateway.getAddress().getPort() + "/slow"))
			.timeout(java.time.Duration.ofMillis(90)).GET().build();
		var ex = assertThrows(ResponseStatusException.class, () -> client.send(req, false));
		assertEquals(504, ex.getStatusCode().value());
		assertEquals(true, ex.getCause() instanceof java.net.http.HttpTimeoutException);
	}

	@Test
	void boardLinkBothDirections() throws Exception {
		publish(source(), "paths");
		var channel = api("/ask", Map.of("text", "净额按渠道")).path("id").asString();
		var cross = api("/ask", Map.of("text", "实收按区域和渠道")).path("id").asString();
		var monthly = api("/ask", Map.of("text", "净额按月")).path("id").asString();
		var input = List.of(Map.of("parent", channel, "chart", "bar"), Map.of("parent", cross, "chart", "table"), Map.of("parent", monthly, "chart", "line"));
		var id = api("/boards", Map.of("title", "交叉复盘", "widgets", input)).path("id").asString();
		var path = "/boards/render";
		var initial = api(path, Map.of("id", id));
		assertEquals(1, initial.at("/widgets/0/links/线下").size());
		assertEquals("线下", initial.at("/widgets/0/links/线下/channel").asString());
		assertEquals("华东", initial.at("/widgets/1/links/华东 · 线上/region").asString());
		assertEquals("线上", initial.at("/widgets/1/links/华东 · 线上/channel").asString());
		assertEquals(0, initial.at("/widgets/2/links").size());
		var offline = api(path, Map.of("id", id, "channel", "线下"));
		assertEquals("region", offline.at("/widgets/0/plan/group").asString());
		assertEquals("region", offline.at("/widgets/1/plan/group").asString());
		assertEquals(55000000, offline.at("/total/current").asLong());
		assertEquals("华北", offline.at("/links/华北/region").asString());
		var east = api(path, Map.of("id", id, "region", "华东"));
		assertEquals("channel", east.at("/widgets/1/plan/group").asString());
		var together = api(path, Map.of("id", id, "region", "华东", "channel", "线上"));
		assertEquals("total", together.at("/plan/group").asString());
		assertEquals("total", together.at("/widgets/1/plan/group").asString());
		assertEquals(0, together.path("links").size());
		assertEquals("month", together.at("/widgets/2/plan/group").asString());
		assertEquals(25000000, together.at("/total/current").asLong());
		assertEquals(35000000, together.at("/widgets/1/total/current").asLong());
		var parent = api(path, Map.of("id", id, "channel", "线下", "resume", true));
		assertFalse(parent.has("links"));
		assertEquals(45000000, drill(parent, "华北", 200).at("/total/current").asLong());
		assertEquals("empty", api(path, Map.of("id", id, "region", "华北", "channel", "线上")).path("status").asString());
		assertEquals(initial, api(path, Map.of("id", id)));
	}

	@Test
	void boardLinkChecksNewGroupsAndFixedScope() throws Exception {
		publish(source(), "fixed");
		var region = api("/ask", Map.of("text", "净额按区域")).path("id").asString();
		var id = api("/boards", Map.of("parent", region, "title", "分组", "chart", "bar")).path("id").asString();
		var fixed = api("/ask", Map.of("text", "线下净额按区域")).path("id").asString();
		var locked = api("/boards", Map.of("parent", fixed, "title", "固定", "chart", "bar")).path("id").asString();
		var path = "/boards/render";
		assertEquals("total", api(path, Map.of("id", locked, "region", "华东")).at("/plan/group").asString());
		api(path, Map.of("id", locked, "channel", "线上"), 422);
		assertEquals(1, api(path, Map.of("id", id)).at("/links/华东").size());
	}

	@Test
	void batchBoards() throws Exception {
		var source = source();
		publish(source, "base");
		var net = api("/ask", Map.of("text", "净额按区域")).path("id").asString();
		var paid = api("/ask", Map.of("text", "实收按区域")).path("id").asString();
		var locked = api("/ask", Map.of("text", "华北净额")).path("id").asString();
		var input = List.of(Map.of("parent", net, "chart", "bar"), Map.of("parent", paid, "chart", "card"));
		var saved = api("/boards", Map.of("title", "联合看板", "widgets", input, "shared", true));
		var key = saved.path("id").asString();
		var result = api("/boards/render", Map.of("id", key, "region", "华东"));
		assertEquals(35000000, result.at("/widgets/0/total/current").asLong());
		assertEquals(45000000, result.at("/widgets/1/total/current").asLong());
		assertEquals("paid", api("/boards/render", Map.of("id", key, "resume", true, "index", 1)).at("/plan/metric").asString());
		api("/boards/render", Map.of("id", key, "resume", true, "index", 2), 422);
		var conflictId = api("/boards", Map.of("title", "预设", "widgets", List.of(input.get(0), Map.of("parent", locked, "chart", "line")))).path("id")
			.asString();
		api("/boards/render", Map.of("id", conflictId, "region", "华东"), 422);
		api("/policies", new Policy("user-7", true, Access.REGIONS, List.of("net"), true, 0));
		api("/policies", new Policy("user-3", true, Access.REGIONS, Access.METRICS, true, 0));
		uid = 7;
		api("/boards/render", Map.of("id", key), 403);
		uid = 3;
		api("/boards/review", Map.of("id", key, "approve", true));
		var copy = Map.of("board", key, "index", 1, "chart", "table");
		api("/boards", Map.of("title", "复制", "widgets", List.of(copy)), 403);
		api("/boards", Map.of("title", "借用", "widgets", input), 409);
		uid = 7;
		assertEquals(0, api("/boards", null).size());
		api("/boards/render", Map.of("id", key), 403);
		api("/boards/render", Map.of("id", key, "resume", true, "index", 0), 403);
		uid = 2001;
		var revision = Map.of("title", "改版", "widgets", List.of(copy, input.get(0)), "baseId", key);
		var updated = api("/boards", revision);
		assertEquals(2, updated.path("revision").asInt());
		assertFalse(updated.path("shared").asBoolean());
		api("/boards", revision, 409);
		api("/boards", Map.of("withdraw", key));
		uid = 3;
		api("/boards/render", Map.of("id", key), 403);
		uid = 2001;
		publish(source, "next");
		var fresh = api("/ask", Map.of("text", "净额")).path("id").asString();
		api("/boards", Map.of("title", "混批", "widgets", List.of(copy, Map.of("parent", fresh, "chart", "bar"))), 409);
		api("/boards/render", Map.of("id", key, "resume", true), 409);
		assertEquals("base", api("/boards/render", Map.of("id", key)).path("batch").asString());
		api("/boards", Map.of("title", "空", "widgets", List.of()), 422);
		api("/boards", Map.of("title", "过多", "widgets", java.util.Collections.nCopies(9, copy)), 422);
	}
}
