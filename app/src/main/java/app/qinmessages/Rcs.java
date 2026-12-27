package app.qinmessages;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Business (RCS) messages that another app left in the phone's message store. Their sender is an
 * agent ID written in base32, and their text can sit in a JSON "card" instead of a text part.
 */
final class Rcs {
    private Rcs() {}

    private static final Pattern CODE = Pattern.compile("[a-z2-7]{8,}");

    /** The agent ID written in a coded sender, or null if [address] is not a readable code. */
    static String decodedId(String address) {
        if (address == null) return null;
        String a = address.toLowerCase(Locale.ROOT);
        if (a.startsWith("sip:")) a = a.substring(4);
        // Whatever follows the code (a domain or another tag) does not matter.
        Matcher code = CODE.matcher(a);
        // Digits alone are a phone number, not a code.
        if (!code.lookingAt() || code.group().matches("[0-9]+")) return null;
        String id = decode(code.group());
        // Ordinary words and random letters decode to junk, which these reject.
        return id.matches("[a-z0-9_.-]+") || id.matches("[a-z0-9-]{2,}_.*") ? id : null;
    }

    /** The name in a business sender's code or agent ID, or null if it is neither. */
    static String businessName(String address) {
        if (address == null) return null;
        String a = address.toLowerCase(Locale.ROOT);
        if (a.startsWith("sip:")) a = a.substring(4);
        String id = decodedId(a);
        if (id == null) {
            // An agent ID written out, with or without its domain.
            id = a.split("@")[0];
            if (!a.contains("@rbm.") && !id.matches("[a-z0-9-]+_[a-z0-9_-]*agent")) return null;
        }
        String word = id.split("[_.@]")[0];
        if (word.isEmpty()) return null;
        for (String known : CASED) if (known.equalsIgnoreCase(word)) return known;
        return word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
    }

    /** Names that are not written with just a first capital. */
    private static final String[] CASED = {"NEETprep", "HSBC", "HDFC", "ICICI", "SBI", "JioTag", "BookMyShow"};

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

    private static final Pattern HEADER = Pattern.compile("[A-Z]{2}-([A-Z0-9]{3,9})(-[PSTG])?");

    /** Header codes of common Indian senders, as code then name. */
    private static final String[] SENDERS = {
            "KOTAK", "Kotak Bank", "HDFC", "HDFC Bank", "ICICI", "ICICI Bank", "SBI", "SBI",
            "AXIS", "Axis Bank", "PNB", "Punjab National Bank", "BOI", "Bank of India",
            "CANBNK", "Canara Bank", "IDFC", "IDFC FIRST Bank", "PAYTM", "Paytm", "PHONPE", "PhonePe",
            "JIO", "Jio", "AIRTEL", "Airtel", "AMAZON", "Amazon", "FLPKRT", "Flipkart",
            "SWIGGY", "Swiggy", "ZOMATO", "Zomato", "IRCTC", "IRCTC", "UIDAI", "Aadhaar",
            "NEETPR", "NEETprep"};

    /**
     * The sender behind a header such as "VM-KOTAKB-S": its name if known, else the code itself.
     * Null if [address] is not a header.
     */
    static String headerName(String address) {
        if (address == null) return null;
        Matcher m = HEADER.matcher(address.toUpperCase(Locale.ROOT));
        if (!m.matches()) return null;
        String code = m.group(1);
        for (int i = 0; i < SENDERS.length; i += 2) {
            if (code.startsWith(SENDERS[i])) return SENDERS[i + 1];
        }
        return code;
    }
}
