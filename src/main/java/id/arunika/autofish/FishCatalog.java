package id.arunika.autofish;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * [katalog-ikan] 285 jenis ikan Magic Fishing dan slot PV tetapnya. Urutan baris di fish_catalog.txt adalah kontrak:
 * ikan ke-i selalu di PV i/54+1 slot i%54, jadi daftar itu hanya boleh ditambah di akhir.
 */
public final class FishCatalog {
    public static final int VAULT_SIZE = 54;
    public static final int FISH_VAULTS = 6;

    /** Slot terkunci milik satu jenis ikan; vault mulai dari 1, slot mulai dari 0. */
    public record Lock(int vault, int slot) {
    }

    private static final List<String> IDS = new ArrayList<>();
    private static final Map<String, Lock> LOCKS = new HashMap<>();
    private static final Map<String, String> NAMES = new HashMap<>();

    static {
        try (InputStream in = FishCatalog.class.getResourceAsStream("/assets/autofish/fish_catalog.txt");
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\t", 2);
                int i = IDS.size();
                IDS.add(parts[0]);
                NAMES.put(parts[0], parts[1]);
                LOCKS.put(parts[0], new Lock(i / VAULT_SIZE + 1, i % VAULT_SIZE));
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private FishCatalog() {
    }

    public static List<String> ids() {
        return List.copyOf(IDS);
    }

    /** null = bukan ikan yang dikenal. */
    public static Lock lockOf(String id) {
        return id == null ? null : LOCKS.get(id);
    }

    public static String nameOf(String id) {
        return NAMES.getOrDefault(id, id);
    }

    /** Ikan yang berhak atas slot ini, atau null untuk slot cadangan di akhir PV 6. */
    public static String ownerOf(int vault, int slot) {
        int i = (vault - 1) * VAULT_SIZE + slot;
        return vault < 1 || slot < 0 || slot >= VAULT_SIZE || i >= IDS.size() ? null : IDS.get(i);
    }
}
