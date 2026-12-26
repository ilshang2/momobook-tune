// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 借書到期清單：files/due.json＝[{"title":"","library":"","due":"YYYY-MM-DD"}]。
 * ha-report.sh 也會讀這個檔，所以一律寫暫存檔再改名，不會被讀到半份。
 */
final class DueStore {
    private DueStore() {}

    static File file(Context c) { return new File(c.getFilesDir(), "due.json"); }

    /** 依到期日排序；沒有登記或讀不到就是空清單。整份壞掉時改名留底，避免下次存檔直接蓋掉。 */
    static synchronized List<DueItem> load(Context c) {
        List<DueItem> r = new ArrayList<>();
        File f = file(c);
        if (f.length() == 0) return r;
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                DueItem d = o == null ? null : DueItem.parse(o.optString("title"), o.optString("library"), o.optString("due"));
                if (d != null) r.add(d);
            }
        } catch (JSONException e) {
            f.renameTo(new File(c.getFilesDir(), "due.json.bad"));
        } catch (IOException e) {
            android.util.Log.e("momotune", "讀 due.json", e);
        }
        return DueItem.sorted(r);
    }

    static synchronized void save(Context c, List<DueItem> items) throws IOException {
        JSONArray a = new JSONArray();
        try {
            for (DueItem i : DueItem.sorted(items))
                a.put(new JSONObject().put("title", i.title).put("library", i.library).put("due", i.due.toString()));
        } catch (JSONException e) {
            throw new IOException(e);
        }
        File tmp = new File(c.getFilesDir(), "due.json.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(a.toString().getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (!tmp.renameTo(file(c))) throw new IOException("due.json 改名失敗");
    }
}
