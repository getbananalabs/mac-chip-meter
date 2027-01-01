import com.android.apksig.ApkSignerEngine;
import com.android.apksig.DefaultApkSignerEngine;
import com.android.apksig.util.DataSource;
import com.android.apksig.util.DataSources;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.List;

/**
 * Signs a package with the library behind apksigner, without the 6 kB of padding that apksigner adds.
 * The padding only helps packages that are far larger than this one.
 *
 * Usage: java -cp apksigner.jar Sign.java unsigned.apk signed.apk keystore password
 */
final class Sign {
    private static final int END_RECORD_SIZE = 22;
    private static final int DIRECTORY_OFFSET = 16;
    private static final int BLOCK_MAGIC_SIZE = 16;
    private static final int PAIR_HEADER_SIZE = 12;
    private static final int PADDING_ID = 0x42726577;

    public static void main(String[] args) throws Exception {
        ByteBuffer apk = ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN);
        int end = apk.capacity() - END_RECORD_SIZE;
        int directory = apk.getInt(end + DIRECTORY_OFFSET);

        byte[] block;
        try (ApkSignerEngine engine = engine(args[2], args[3].toCharArray())) {
            ApkSignerEngine.OutputApkSigningBlockRequest request =
                    engine.outputZipSections(part(apk, 0, directory), part(apk, directory, end), part(apk, end, apk.capacity()));
            block = withoutPadding(request.getApkSigningBlock());
        }
        apk.putInt(end + DIRECTORY_OFFSET, directory + block.length);
        try (FileOutputStream out = new FileOutputStream(args[1])) {
            out.write(apk.array(), 0, directory);
            out.write(block);
            out.write(apk.array(), directory, apk.capacity() - directory);
        }
    }

    private static ApkSignerEngine engine(String path, char[] password) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(path)) {
            store.load(in, password);
        }
        String alias = store.aliases().nextElement();
        DefaultApkSignerEngine.SignerConfig signer = new DefaultApkSignerEngine.SignerConfig.Builder("signer",
                (PrivateKey) store.getKey(alias, password), List.of((X509Certificate) store.getCertificate(alias))).build();
        return new DefaultApkSignerEngine.Builder(List.of(signer), 26)
                .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(false).build();
    }

    private static DataSource part(ByteBuffer apk, int from, int to) {
        return DataSources.asDataSource(apk.duplicate().position(from).limit(to).slice());
    }

    /** The signature does not cover its own block, so a pair without meaning can go. */
    private static byte[] withoutPadding(byte[] block) {
        ByteBuffer in = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = ByteBuffer.allocate(block.length).order(ByteOrder.LITTLE_ENDIAN);
        int pairsEnd = block.length - Long.BYTES - BLOCK_MAGIC_SIZE;
        out.position(Long.BYTES);
        for (int at = Long.BYTES; at < pairsEnd; ) {
            int size = Long.BYTES + (int) in.getLong(at);
            if (in.getInt(at + PAIR_HEADER_SIZE - Integer.BYTES) != PADDING_ID) out.put(block, at, size);
            at += size;
        }
        long size = out.position() + BLOCK_MAGIC_SIZE;
        out.putLong(size).put(block, block.length - BLOCK_MAGIC_SIZE, BLOCK_MAGIC_SIZE);
        out.putLong(0, size);
        byte[] result = new byte[out.position()];
        out.flip().get(result);
        return result;
    }
}
