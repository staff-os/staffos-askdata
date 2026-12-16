
package io.staffos.askdata;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.Objects;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@RestController
@RestControllerAdvice
class WebConfig implements WebMvcConfigurer {
	final Store db;
	final Access access;

	WebConfig(Store store, Access access) {
		db = store;
		this.access = access;
	}

	@GetMapping("/healthz")
	Object health() {
		return Map.of("status", db.db.queryForObject("SELECT 1", Integer.class) == 1 ? "up" : "down", "version", "0.5.0");
	}

	@GetMapping(value = "/.well-known/staffos-manifest.yaml", produces = "application/yaml")
	ClassPathResource manifest() {
		return new ClassPathResource("META-INF/manifest.yaml");
	}

	@ExceptionHandler(ResponseStatusException.class)
	ResponseEntity<?> error(ResponseStatusException e) {
		return ResponseEntity.status(e.getStatusCode()).body(Map.of("detail", Objects.toString(e.getReason(), "操作未完成，请检查账号或数据连接")));
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
				res.setHeader("Cache-Control", "no-store");
				return true;
			}

			@Override
			public void afterCompletion(HttpServletRequest req, HttpServletResponse res, Object handler, Exception ex) {
				if (req.getAttribute("uid") != null) {
					db.db.update("INSERT INTO audit(tenant,actor,action,outcome,policy) VALUES(?,?,?,?,?)", req.getAttribute("tenant"), req.getAttribute("uid"),
						Boolean.TRUE.equals(req.getAttribute("auditExport")) ? "/audit/export" : req.getRequestURI(), res.getStatus(),
						Objects.toString(req.getAttribute("policy"), "拒绝"));
				}
			}
		});
	}
}
