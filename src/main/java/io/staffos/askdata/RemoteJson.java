
package io.staffos.askdata;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class RemoteJson {
	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
	private final ObjectMapper mapper;

	RemoteJson(ObjectMapper mapper) {
		this.mapper = mapper;
	}

	JsonNode send(HttpRequest request, boolean session) {
		return send(request, session, false);
	}

	JsonNode send(HttpRequest request, boolean session, boolean missingAllowed) {
		try {
			var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
			if (missingAllowed && response.statusCode() == 404) {
				return mapper.createObjectNode();
			}
			if (session && response.statusCode() == 401) {
				throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
			}
			if (session && response.statusCode() == 403) {
				throw new ResponseStatusException(HttpStatus.FORBIDDEN);
			}
			if (response.statusCode() == 200 && response.body().length <= 1048576) {
				return mapper.readTree(response.body());
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (java.net.http.HttpTimeoutException e) {
			throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "上游响应超时", e);
		} catch (IOException | tools.jackson.core.JacksonException ignored) {
			// 不记录会话、模型响应或上游错误正文。
		}
		throw new ResponseStatusException(session ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY);
	}
}
