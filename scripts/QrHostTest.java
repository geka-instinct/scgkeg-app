import io.nayuki.qrcodegen.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.security.MessageDigest;
import javax.imageio.ImageIO;

// Host-side QR verification: render exactly like the app
// (ECC MEDIUM, 4-module quiet zone, integer scale, black on white),
// write PNG for an independent decoder (ZXing) and print the
// module-matrix SHA-256 as a golden vector.
public class QrHostTest {
    public static void main(String[] args) throws Exception {
        String payload = args[0];
        QrCode qr = QrCode.encodeText(payload, QrCode.Ecc.MEDIUM);
        int border = 4, scale = 10;
        int size = (qr.size + border * 2) * scale;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++)
                img.setRGB(x, y, 0xFFFFFF);
        StringBuilder matrix = new StringBuilder();
        for (int y = 0; y < qr.size; y++) {
            for (int x = 0; x < qr.size; x++) {
                boolean dark = qr.getModule(x, y);
                matrix.append(dark ? '1' : '0');
                if (dark)
                    for (int dy = 0; dy < scale; dy++)
                        for (int dx = 0; dx < scale; dx++)
                            img.setRGB((x + border) * scale + dx,
                                       (y + border) * scale + dy, 0x000000);
            }
            matrix.append('\n');
        }
        ImageIO.write(img, "png", new File(args[1]));
        byte[] hash = MessageDigest.getInstance("SHA-256")
            .digest(matrix.toString().getBytes("UTF-8"));
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) hex.append(String.format("%02x", b));
        System.out.println("version=" + qr.version + " size=" + qr.size
            + " mask=" + qr.mask + " matrix_sha256=" + hex);
    }
}
