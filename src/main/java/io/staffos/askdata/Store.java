
package io.staffos.askdata;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Component
class Store {
	final JdbcTemplate db;
	final ObjectMapper json;

	Store(JdbcTemplate db, ObjectMapper json) {
		this.db = db;
		this.json = json;
	}

	static void check(boolean ok, String detail) {
		if (!ok) {
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, detail);
		}
	}

	static void permit(boolean ok) {
		if (!ok) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "没有此操作或数据范围的权限");
		}
	}

	static void conflict(boolean ok, String detail) {
		if (!ok) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, detail);
		}
	}

	static String id() {
		return UUID.randomUUID().toString();
	}

	static String hash(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	<T> List<T> all(long t, String kind, Class<T> cls) {
		return db.query("SELECT content FROM asset WHERE tenant=? AND kind=? ORDER BY modified DESC,id", (r, i) -> json.readValue(r.getString(1), cls), t,
			kind);
	}

	<T> T get(long t, String kind, String id, Class<T> cls) {
		var rows = db.query("SELECT content FROM asset WHERE tenant=? AND kind=? AND id=?", (r, i) -> json.readValue(r.getString(1), cls), t, kind, id);
		return rows.isEmpty() ? null : rows.get(0);
	}

	<T> T need(long t, String kind, String id, Class<T> cls) {
		T value = get(t, kind, id, cls);
		conflict(value != null, "记录不存在或已失效");
		return value;
	}

	void put(long t, String kind, String id, long uid, Object content) {
		String s = json.writeValueAsString(content);
		if (db.update("UPDATE asset SET content=?,owner_id=?,modified=current_timestamp WHERE tenant=? AND kind=? AND id=?", s, uid, t, kind, id) == 0) {
			db.update("INSERT INTO asset(tenant,kind,id,owner_id,content) VALUES(?,?,?,?,?)", t, kind, id, uid, s);
		}
	}

	void remove(long t, String kind, String id) {
		db.update("DELETE FROM asset WHERE tenant=? AND kind=? AND id=?", t, kind, id);
	}

	void run(long t, String source, String status, String detail) {
		db.update("INSERT INTO sync_run(tenant,source_id,status,detail) VALUES(?,?,?,?)", t, source, status, detail);
	}
}
