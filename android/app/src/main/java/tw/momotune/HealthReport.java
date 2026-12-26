// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 健康報告的內容：分段的「項目＝值」。所有值都先過 HealthFilter；讀不到就是「未知」，不猜。 */
final class HealthReport {
    static final String UNKNOWN = "未知";

    enum Level {
        INFO(""), OK("正常"), WARN("注意"), DANGER("紅線");
        final String label;
        Level(String l) { label = l; }
    }

    static final class Item {
        final String key, value;
        final Level level;
        Item(String k, String v, Level l) { key = k; value = v; level = l; }
        String line() {
            String mark = level == Level.WARN ? "⚠ 注意　" : level == Level.DANGER ? "⛔ 紅線　" : "";
            return mark + key + "：" + value;
        }
    }

    final String created;
    private final Map<String, List<Item>> sections = new LinkedHashMap<>();
    private String cur = "";

    HealthReport(String created) { this.created = created; }

    HealthReport section(String name) {
        cur = name;
        sections.computeIfAbsent(name, k -> new ArrayList<>());
        return this;
    }

    void add(String key, String value) { add(key, value, Level.INFO); }

    void add(String key, String value, Level level) { put(key, HealthFilter.text(value), level); }

    /** 套件版本：不套 IP 規則（見 HealthFilter.version）。 */
    void addVersion(String key, String version, String after, Level level) {
        String v = HealthFilter.version(version);
        put(key, v == null || v.trim().isEmpty() ? null : v + (after == null ? "" : HealthFilter.text(after)), level);
    }

    private void put(String key, String v, Level level) {
        if (HealthFilter.secretKey(key)) return;
        boolean none = v == null || v.trim().isEmpty();
        sections.computeIfAbsent(cur, k -> new ArrayList<>())
                .add(new Item(HealthFilter.text(key), none ? UNKNOWN : v.trim(), none ? Level.INFO : level));
    }

    Map<String, List<Item>> sections() { return sections; }

    int count(Level l) {
        int n = 0;
        for (List<Item> s : sections.values()) for (Item i : s) if (i.level == l) n++;
        return n;
    }

    String toText() {
        StringBuilder b = new StringBuilder("momotune 健康報告　").append(created).append('\n')
                .append("（唯讀收集；不含序號、MAC、IP、Wi-Fi 名稱、權杖）\n");
        for (Map.Entry<String, List<Item>> e : sections.entrySet()) {
            b.append("\n【").append(e.getKey()).append("】\n");
            for (Item i : e.getValue()) b.append(i.line()).append('\n');
        }
        return b.toString();
    }

    /** 給 org.json 的 JSONObject 用的純 Java 結構。 */
    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>(), secs = new LinkedHashMap<>();
        m.put("format", "momotune-health");
        m.put("version", 1);
        m.put("created", created);
        for (Map.Entry<String, List<Item>> e : sections.entrySet()) {
            List<Object> l = new ArrayList<>();
            for (Item i : e.getValue()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("key", i.key);
                o.put("value", i.value.equals(UNKNOWN) ? "unknown" : i.value);
                o.put("level", i.level.name().toLowerCase(java.util.Locale.ROOT));
                l.add(o);
            }
            secs.put(e.getKey(), l);
        }
        m.put("sections", secs);
        return m;
    }
}
