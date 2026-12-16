/**
 * @platform/portal-sdk — Zero-dependency Portal Bridge Protocol (< 5KB)
 *
 * Enables heterogeneous child products (Vue 2, Vue 3, React, Angular, etc.) hosted under
 * same-origin `/apps/<productKey>/` to synchronize theme, route, session expiry, and
 * global dictionary events with `platform-portal`.
 */

export const PORTAL_BRIDGE_CHANNEL = "staffos-platform-portal-v1";

export type PortalTheme = "light" | "dark" | "blue-nssa";

export type PortalMessage =
  | {
      channel: typeof PORTAL_BRIDGE_CHANNEL;
      type: "PORTAL_INIT";
      payload: { theme: PortalTheme; productKey: string; hideChrome: boolean };
    }
  | {
      channel: typeof PORTAL_BRIDGE_CHANNEL;
      type: "THEME_CHANGE";
      payload: { theme: PortalTheme };
    }
  | {
      channel: typeof PORTAL_BRIDGE_CHANNEL;
      type: "ROUTE_SYNC";
      payload: { path: string; title?: string };
    }
  | {
      channel: typeof PORTAL_BRIDGE_CHANNEL;
      type: "SESSION_EXPIRED";
      payload: { reason?: string };
    }
  | {
      channel: typeof PORTAL_BRIDGE_CHANNEL;
      type: "DICT_UPDATED";
      payload: { group: string };
    };

export interface PortalBridgeHandlers {
  onInit?: (payload: {
    theme: PortalTheme;
    productKey: string;
    hideChrome: boolean;
  }) => void;
  onThemeChange?: (theme: PortalTheme) => void;
  onDictUpdated?: (group: string) => void;
}

export function isEmbeddedInPortal(): boolean {
  try {
    return typeof window !== "undefined" && window.self !== window.top;
  } catch {
    return true;
  }
}

export function createChildBridge(handlers: PortalBridgeHandlers = {}) {
  const origin = window.location.origin;

  const listener = (event: MessageEvent) => {
    if (event.origin !== origin || event.source !== window.parent) {
      return;
    }
    const data = event.data as PortalMessage | undefined;
    if (!data || data.channel !== PORTAL_BRIDGE_CHANNEL) {
      return;
    }
    switch (data.type) {
      case "PORTAL_INIT":
        handlers.onInit?.(data.payload);
        break;
      case "THEME_CHANGE":
        handlers.onThemeChange?.(data.payload.theme);
        break;
      case "DICT_UPDATED":
        handlers.onDictUpdated?.(data.payload.group);
        break;
    }
  };

  window.addEventListener("message", listener);

  const postToParent = (msg: PortalMessage) => {
    if (isEmbeddedInPortal()) {
      window.parent.postMessage(msg, origin);
    }
  };

  return {
    notifyRouteChange(path: string, title?: string) {
      postToParent({
        channel: PORTAL_BRIDGE_CHANNEL,
        type: "ROUTE_SYNC",
        payload: { path, title },
      });
    },
    notifySessionExpired(reason?: string) {
      postToParent({
        channel: PORTAL_BRIDGE_CHANNEL,
        type: "SESSION_EXPIRED",
        payload: { reason },
      });
    },
    destroy() {
      window.removeEventListener("message", listener);
    },
  };
}
