package com.tac5studios.elementsshieldwall.join;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Io;
import com.tac5studios.elementsshieldwall.data.Json;

import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * VPN / proxy / hosting ranges. Free X4BNet lists (MIT), downloaded on start and every list_refresh_hours,
 * cached in vpn_lists.cache. Lookups are a binary search in memory: no web request per player.
 */
public final class Vpn {

    /** X4BNet lists_vpn on GitHub. */
    private static final String LISTS = "https://raw.githubusercontent.com/X4BNet/lists_vpn/main/output/";
    private static final String[] FILES = {"datacenter/ipv4.txt", "vpn/ipv4.txt", "datacenter/ipv6.txt", "vpn/ipv6.txt"};

    public record Hit(String range, String list) {}

    private record Range(BigInteger lo, BigInteger hi, String text, String list) {}

    private static volatile Range[] ranges = new Range[0];
    private static volatile Range[] allow = new Range[0];
    private static long nextRefresh;

    private Vpn() {}

    private static Path cache() {
        return Json.dir().resolve("vpn_lists.cache");
    }

    /** Server start and reload: read the cache now, download fresh lists in the background. */
    public static void start(boolean download) {
        allow = parse(Cfg.VPN.strings("allow_ranges"));
        loadCache();
        if (download && Features.on("vpn")) refresh();
    }

    public static void tick() {
        if (!Features.on("vpn") || nextRefresh == 0) return;
        if (System.currentTimeMillis() > nextRefresh) refresh();
    }

    private static void refresh() {
        nextRefresh = System.currentTimeMillis() + Math.max(1, Cfg.VPN.num("list_refresh_hours", 24)) * 3_600_000L;
        List<String> lists = Cfg.VPN.strings("lists");
        Io.web(() -> {
            StringBuilder all = new StringBuilder();
            int got = 0;
            for (String f : FILES) {
                String list = f.substring(0, f.indexOf('/'));
                if (!lists.isEmpty() && !lists.contains(list)) continue;
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(LISTS + f)).timeout(Duration.ofSeconds(30))
                            .header("User-Agent", Io.userAgent()).GET().build();
                    HttpResponse<String> res = Io.HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                    if (res.statusCode() != 200) continue;
                    for (String line : res.body().split("\n")) {
                        line = line.trim();
                        if (!line.isEmpty() && !line.startsWith("#")) all.append(list).append(' ').append(line).append('\n');
                    }
                    got++;
                } catch (Exception e) {
                    ElementsShieldWall.LOGGER.warn("[ShieldWall] VPN list {} couldn't be downloaded: {}", f, e.toString());
                }
            }
            if (got == 0) return; // keep the cache
            try {
                Files.createDirectories(cache().getParent());
                Files.writeString(cache(), all.toString(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                ElementsShieldWall.LOGGER.warn("[ShieldWall] Couldn't write the VPN cache: {}", e.toString());
            }
            loadCache();
        });
    }

    private static void loadCache() {
        List<String> lines = new ArrayList<>();
        try {
            if (Files.exists(cache())) lines = Files.readAllLines(cache(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        List<Range> out = new ArrayList<>();
        for (String l : lines) {
            int sp = l.indexOf(' ');
            if (sp <= 0) continue;
            Range r = range(l.substring(sp + 1).trim(), l.substring(0, sp));
            if (r != null) out.add(r);
        }
        for (String extra : Cfg.VPN.strings("extra_ranges")) {
            Range r = range(extra.trim(), "extra");
            if (r != null) out.add(r);
        }
        out.sort(Comparator.comparing(Range::lo));
        ranges = out.toArray(new Range[0]);
        ElementsShieldWall.LOGGER.info("[ShieldWall] {} VPN and hosting ranges loaded", ranges.length);
    }

    private static Range[] parse(List<String> list) {
        List<Range> out = new ArrayList<>();
        for (String s : list) {
            Range r = range(s.trim(), "allow");
            if (r != null) out.add(r);
        }
        out.sort(Comparator.comparing(Range::lo));
        return out.toArray(new Range[0]);
    }

    static Range range(String cidr, String list) {
        try {
            String ip = cidr;
            int bits = -1;
            int slash = cidr.indexOf('/');
            if (slash > 0) {
                ip = cidr.substring(0, slash);
                bits = Integer.parseInt(cidr.substring(slash + 1));
            }
            byte[] addr = InetAddress.getByName(ip).getAddress();
            int total = addr.length * 8;
            if (bits < 0) bits = total;
            BigInteger base = new BigInteger(1, addr);
            BigInteger hostMask = BigInteger.ONE.shiftLeft(total - bits).subtract(BigInteger.ONE);
            BigInteger lo = base.andNot(hostMask);
            BigInteger hi = lo.or(hostMask);
            // keep v4 and v6 apart: v6 values are offset so the two never overlap
            if (addr.length == 16) {
                lo = lo.setBit(140);
                hi = hi.setBit(140);
            }
            return new Range(lo, hi, cidr, list);
        } catch (Exception e) {
            return null;
        }
    }

    private static BigInteger value(String ip) {
        try {
            if (ip.contains(":") || ip.matches("[0-9.]+")) {
                byte[] a = InetAddress.getByName(ip).getAddress();
                BigInteger v = new BigInteger(1, a);
                return a.length == 16 ? v.setBit(140) : v;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static Hit match(String ip) {
        BigInteger v = value(ip);
        if (v == null) return null;
        if (find(allow, v) != null) return null;
        Range r = find(ranges, v);
        return r == null ? null : new Hit(r.text, r.list);
    }

    private static Range find(Range[] rs, BigInteger v) {
        int lo = 0, hi = rs.length - 1, best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (rs[mid].lo.compareTo(v) <= 0) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        // ranges can nest: walk back over the ones that start before v
        for (int i = best; i >= 0 && i > best - 64; i--) if (rs[i].hi.compareTo(v) >= 0) return rs[i];
        return null;
    }

    public static int size() {
        return ranges.length;
    }

    public static Map<String, Integer> counts() {
        Map<String, Integer> m = new LinkedHashMap<>();
        Arrays.stream(ranges).forEach(r -> m.merge(r.list, 1, Integer::sum));
        return m;
    }
}
