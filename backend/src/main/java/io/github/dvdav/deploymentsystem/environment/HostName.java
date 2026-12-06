package io.github.dvdav.deploymentsystem.environment;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Locale;

final class HostName {
    static String normalize(String input) {
        String name = input == null ? "" : input.strip().toLowerCase(Locale.ROOT);
        if (name.isEmpty() || name.length() > 253) {
            throw invalid();
        }
        if (name.contains(":")) {
            return normalizeIpv6(name);
        }
        if (name.matches("[0-9.]+") && name.contains(".")) {
            var octets = name.split("\\.", -1);
            if (octets.length != 4) {
                throw invalid();
            }
            for (String octet : octets) {
                if (!octet.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(octet) > 255) {
                    throw invalid();
                }
            }
            return name;
        }
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        for (String label : name.split("\\.", -1)) {
            if (!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) {
                throw invalid();
            }
        }
        return name;
    }

    private static String normalizeIpv6(String name) {
        try {
            if (!name.contains(":") || !name.matches("[a-f0-9:.]+")) {
                throw invalid();
            }
            // The required colon restricts this call to literal parsing and prevents DNS lookup.
            InetAddress address = InetAddress.getByName(name);
            return address instanceof Inet6Address ? formatIpv6(address.getAddress()) : "::ffff:" + address.getHostAddress();
        } catch (java.net.UnknownHostException ex) {
            throw invalid();
        }
    }

    private static String formatIpv6(byte[] bytes) {
        var words = new ArrayList<String>(8);
        int start = -1, longest = 1, run = 0;
        for (int i = 0; i < bytes.length; i += 2) {
            int value = ((bytes[i] & 255) << 8) | (bytes[i + 1] & 255);
            words.add(Integer.toHexString(value));
            run = value == 0 ? run + 1 : 0;
            if (run > longest) {
                longest = run;
                start = words.size() - run;
            }
        }
        if (start < 0) {
            return String.join(":", words);
        }
        return String.join(":", words.subList(0, start)) + "::"
                + String.join(":", words.subList(start + longest, words.size()));
    }

    private static EnvironmentService.InvalidInput invalid() {
        return new EnvironmentService.InvalidInput("Enter a hostname, FQDN, IPv4 or IPv6 address.");
    }
}
