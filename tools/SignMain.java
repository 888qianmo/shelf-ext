import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;

import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 用 apksig 给模块 APK 做 v1+v2 签名，并回读校验。 */
public class SignMain {
    public static void main(String[] a) throws Exception {
        String in = a[0], out = a[1], ksPath = a[2], pass = a[3], alias = a[4];

        KeyStore ks = KeyStore.getInstance("PKCS12");
        FileInputStream fis = new FileInputStream(ksPath);
        try {
            ks.load(fis, pass.toCharArray());
        } finally {
            fis.close();
        }
        PrivateKey key = (PrivateKey) ks.getKey(alias, pass.toCharArray());
        List<X509Certificate> chain = new ArrayList<X509Certificate>();
        Certificate[] cc = ks.getCertificateChain(alias);
        for (int i = 0; cc != null && i < cc.length; i++) chain.add((X509Certificate) cc[i]);
        if (key == null || chain.isEmpty()) throw new IllegalStateException("keystore alias 取不到私钥/证书");

        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder("ShelfMax", key, chain).build();
        new ApkSigner.Builder(Collections.singletonList(cfg))
                .setInputApk(new File(in))
                .setOutputApk(new File(out))
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(false)
                .build()
                .sign();
        System.out.println("signed -> " + out);

        ApkVerifier.Result r = new ApkVerifier.Builder(new File(out)).build().verify();
        System.out.println("verify ok=" + r.isVerified()
                + " v1=" + r.isVerifiedUsingV1Scheme()
                + " v2=" + r.isVerifiedUsingV2Scheme()
                + " signers=" + r.getSignerCertificates().size());
    }
}
