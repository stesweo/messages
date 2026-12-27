package app.qinmessages;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Business (RCS) messages that another app left in the phone's message store. Their sender is an
 * agent ID written in base32, and their text can sit in a JSON "card" instead of a text part.
 */
final class Rcs {
    private Rcs() {}

    private static final Pattern CODE = Pattern.compile("[a-z2-7]{16,}");

    /** "Neetprep" for the code of "neetprep_..._agent", or null if this is no business sender. */
    static String businessName(String address) {
        if (address == null) return null;
        String a = address.toLowerCase(Locale.ROOT);
        if (a.startsWith("sip:")) a = a.substring(4);
        int at = a.indexOf('@');
        String user = (at < 0 ? a : a.substring(0, at)).split("\\(")[0].trim();
        boolean coded = CODE.matcher(user).matches();
        String id = coded ? decode(user) : user;
        boolean rbm = at >= 0 && a.substring(at + 1).startsWith("rbm.");
        // Without the domain, it must read like an agent ID: words joined by underscores.
        boolean agent = id.matches(coded ? "[a-z0-9-]+_[a-z0-9_-]+" : "[a-z0-9-]+_[a-z0-9_-]*agent");
        if (!rbm && !agent) return null;
        String word = id.split("[_@]")[0];
        if (word.isEmpty()) return null;
        return word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
    }

    private static String decode(String code) {
        StringBuilder out = new StringBuilder();
        int bits = 0, count = 0;
        for (char ch : code.toCharArray()) {
            bits = (bits << 5) | (ch >= 'a' ? ch - 'a' : ch - '2' + 26);
            count += 5;
            if (count >= 8) {
                count -= 8;
                out.append((char) ((bits >> count) & 0xFF));
                bits &= (1 << count) - 1;
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    /** The titles, text and links of a card, or null if [json] is not one. */
    static String cardText(String json) {
        StringBuilder out = new StringBuilder();
        try {
            walk(new JSONObject(json.trim()), out);
        } catch (JSONException e) {
            return null;
        }
        return out.length() == 0 ? null : out.toString().trim();
    }

    private static void walk(Object node, StringBuilder out) throws JSONException {
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) walk(a.get(i), out);
            return;
        }
        if (!(node instanceof JSONObject)) return;
        JSONObject o = (JSONObject) node;
        for (String key : new String[]{"title", "description", "text"}) {
            Object v = o.opt(key);
            if (v instanceof String) line(out, (String) v);
        }
        // A button that opens a page: its label and the address.
        JSONObject url = o.optJSONObject("urlAction");
        if (url != null) {
            JSONObject open = url.optJSONObject("openUrl");
            if (open != null) line(out, o.optString("displayText") + ": " + open.optString("url"));
        }
        // Objects do not keep their order, so go through the known containers in reading order.
        for (String key : new String[]{"message", "generalPurposeCard", "generalPurposeCardCarousel",
                "content", "suggestions", "action"}) {
            Object v = o.opt(key);
            if (v != null) walk(v, out);
        }
    }

    private static void line(StringBuilder out, String s) {
        if (s.trim().isEmpty()) return;
        if (out.length() > 0) out.append('\n');
        out.append(s.trim());
    }
}
