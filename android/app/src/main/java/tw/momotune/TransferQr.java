package tw.momotune;

import android.graphics.Bitmap;
import android.graphics.Color;
import java.util.Arrays;

/** 把網址畫成 QR 圖。只放網址，驗證碼要自己看閱讀器畫面輸入。 */
final class TransferQr {
    /** 純黑白、每格整數像素、四周至少留白 4 格；px 太小時會放大到每格 1 像素。 */
    static Bitmap render(String text, int px) {
        boolean[][] q = TransferQrCode.encode(text);
        int n = q.length, cell = Math.max(1, px / (n + 8)), size = Math.max(px, n + 8), off = (size - n * cell) / 2;
        int[] c = new int[size * size];
        Arrays.fill(c, Color.WHITE);
        for (int y = 0; y < n * cell; y++) for (int x = 0; x < n * cell; x++)
            if (q[y / cell][x / cell]) c[(y + off) * size + x + off] = Color.BLACK;
        return Bitmap.createBitmap(c, size, size, Bitmap.Config.ARGB_8888);
    }

    private TransferQr() {}
}
