package dev.khmercraft.share.web;

import dev.khmercraft.share.domain.SharePreview;
import java.math.RoundingMode;

/**
 * The pages link-preview crawlers read (Telegram, Facebook, WhatsApp, Discord, Slack): Open Graph and Twitter tags,
 * no script. A person who opens the link is sent on by a meta refresh, which also works under a strict CSP. Every
 * value from catalog or store is escaped for both text and attributes.
 */
public final class SharePage {

    private static final String SITE = "Psara";
    private static final String BODY_STYLE = "font-family:system-ui,sans-serif;padding:24px;color:#241f19";

    private SharePage() {
    }

    public static String preview(SharePreview preview) {
        String target = escape(preview.targetUrl());
        String title = preview.title();
        String image = preview.imageUrl();
        StringBuilder head = new StringBuilder();
        line(head, "<meta charset=\"utf-8\">");
        line(head, "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">");
        line(head, "<title>" + escape(title) + " | " + SITE + "</title>");
        line(head, "<meta name=\"robots\" content=\"noindex\">");
        line(head, "<link rel=\"canonical\" href=\"" + target + "\">");
        meta(head, "property", "og:site_name", SITE);
        meta(head, "property", "og:type", preview.kind() == SharePreview.Kind.PRODUCT ? "product" : "website");
        meta(head, "property", "og:title", title);
        meta(head, "property", "og:description", preview.description());
        meta(head, "property", "og:url", preview.canonicalUrl());
        meta(head, "property", "og:image", image);
        meta(head, "property", "og:image:alt", image == null ? null : title);
        if (preview.price() != null) {
            meta(head, "property", "product:price:amount", preview.price().setScale(2, RoundingMode.HALF_UP).toPlainString());
            meta(head, "property", "product:price:currency", "USD");
        }
        meta(head, "name", "description", preview.description());
        meta(head, "name", "twitter:card", image == null ? "summary" : "summary_large_image");
        meta(head, "name", "twitter:title", title);
        meta(head, "name", "twitter:description", preview.description());
        meta(head, "name", "twitter:image", image);
        line(head, "<meta http-equiv=\"refresh\" content=\"0;url=" + target + "\">");
        return "<!doctype html>\n<html lang=\"en\">\n<head>\n" + head + "</head>\n"
                + "<body style=\"" + BODY_STYLE + "\">\n"
                + "<p>Opening <a href=\"" + target + "\">" + escape(title) + "</a> on " + SITE + "…</p>\n"
                + "</body>\n</html>\n";
    }

    /** One page for every "no" (missing, archived, unfinished), so links cannot be used to probe. */
    public static String unavailable(String homeUrl) {
        return page("Link unavailable",
                "<h1 style=\"font-size:20px\">This link is no longer available</h1>\n"
                        + "<p>The item may have been removed or the store is not open yet.</p>\n"
                        + "<p><a href=\"" + escape(homeUrl) + "\">Browse " + SITE + "</a></p>\n");
    }

    /** When catalog or store cannot answer: says nothing about the item, and is never cached. */
    public static String busy(String homeUrl) {
        return page("Try again soon",
                "<h1 style=\"font-size:20px\">This preview cannot be shown right now</h1>\n"
                        + "<p>Please try again in a moment.</p>\n"
                        + "<p><a href=\"" + escape(homeUrl) + "\">Browse " + SITE + "</a></p>\n");
    }

    private static String page(String title, String body) {
        return "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "<title>" + title + " | " + SITE + "</title>\n<meta name=\"robots\" content=\"noindex\">\n</head>\n"
                + "<body style=\"" + BODY_STYLE + "\">\n" + body + "</body>\n</html>\n";
    }

    private static void meta(StringBuilder head, String attribute, String key, String value) {
        if (value != null && !value.isEmpty()) {
            line(head, "<meta " + attribute + "=\"" + key + "\" content=\"" + escape(value) + "\">");
        }
    }

    private static void line(StringBuilder head, String text) {
        head.append(text).append('\n');
    }

    /** Escapes for HTML text and attribute values alike. */
    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
