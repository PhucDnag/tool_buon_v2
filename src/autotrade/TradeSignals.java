package autotrade;

/** Pure matching rules, shared by live adapter and tests. */
public final class TradeSignals {
    public static boolean animalNotFound(String text) {
        String s=TradeStock.normalize(text).replace('\n',' ').replace('\r',' ');
        while (s.indexOf("  ")>=0) s=s.replaceAll("  "," ");
        return s.indexOf("khong thay")>=0
                && (s.indexOf("con vat buon")>=0 || s.indexOf("thu buon")>=0)
                && s.indexOf("co muon")<0;
    }
    public static boolean replaceAnimalConfirmation(String text) {
        String s=TradeStock.normalize(text).replace('\n',' ').replace('\r',' ').replace('\u00a0',' ');
        while (s.indexOf("  ")>=0) s=s.replaceAll("  "," ");
        return s.indexOf("con vat buon")>=0 && s.indexOf("co muon huy")>=0
                && s.indexOf("thu cu")>=0 && s.indexOf("tao con thu moi")>=0;
    }
    public static boolean animalUseConfirmation(String text) {
        String s=TradeStock.normalize(text);
        return s.indexOf("co muon su dung")>=0 && s.indexOf("thoi gian")>=0
                && s.indexOf("di buon")>=0 && s.indexOf("con lai")>=0;
    }
    public static boolean startTradeConfirmation(String text) {
        String raw=TradeStock.normalize(text); StringBuffer compact=new StringBuffer();
        boolean space=false;
        for (int i=0;i<raw.length();i++) {
            char c=raw.charAt(i);
            if (c<=' ' || c=='\u00a0') { if (!space) compact.append(' '); space=true; }
            else { compact.append(c); space=false; }
        }
        String s=compact.toString();
        return contains(s,new String[]{"chuyen di buon","chuyen buon"})
                && s.indexOf("hoan thanh")>=0 && s.indexOf("thoi han")>=0
                && s.indexOf("da quy")>=0 && s.indexOf("co muon di")>=0;
    }

    public static boolean contains(String text, String[] words) {
        for (int i = 0; i < words.length; i++) if (text.indexOf(words[i]) >= 0) return true;
        return false;
    }

    public static boolean ambiguousCannotBuy(String text) {
        if (text == null) return false;
        String s = TradeStock.normalize(text);
        return s.equals("khong the mua") || s.equals("khong the mua!") || s.equals("khong the mua.");
    }

    public static boolean full(String text) {
        String s = TradeStock.normalize(text);
        return ambiguousCannotBuy(text) || contains(s, new String[]{
            "cho da day", "cho day hang", "thu da day", "khong the mua them",
            "khong the cho them", "vuot qua suc cho", "day hang", "da day",
            "suc chua toi da", "day roi"
        });
    }

    public static boolean depleted(String text) {
        if (text == null) return false;
        String s = TradeStock.normalize(text);
        if (s.indexOf("chua het") >= 0) return false;
        return contains(s, new String[]{
            "het hang", "het da quy", "khong con hang", "khong con da quy",
            "da het hang", "da het", "vat pham da het", "da ban het",
            "het kim cuong", "het rubi", "het ruby", "het riuby", "het saphia", "het sapphire",
            "khong con kim cuong", "khong con rubi", "khong con ruby", "khong con riuby",
            "khong con saphia", "khong con sapphire", "khong con loai",
            "so luong khong du", "khong du so luong", "khong du hang", "khong du da quy",
            "trong kho khong"
        });
    }

    public static boolean buyConfirmation(String text, int gem) {
        if (text == null) return false;
        if (full(text) || depleted(text) || tooFast(text) || animalNotFound(text) || destroysTrip(text)) return false;
        String s = TradeStock.normalize(text);
        if (contains(s, new String[]{
            "khong the", "khong du", "khong con", "that bai", "chua du", "bi loi", "het thoi gian"
        })) return false;
        return gem(s, gem) || s.indexOf("mua") >= 0 || s.indexOf("da quy") >= 0 || s.indexOf("hang") >= 0;
    }

    public static boolean tooFast(String text) {
        if (text == null) return false;
        String s = TradeStock.normalize(text);
        return contains(s, new String[]{
            "thao tac qua nhanh", "qua nhanh", "xin cho vai giay", "xin cho giay lat", "vui long cho vai giay"
        });
    }

    public static int cargo(String text) {
        String s = TradeStock.normalize(text);
        String[] labels = {
            "dang cho", "so hang:", "so hang", "so luong hang:", "so luong hang",
            "so luong:", "so luong", "hang hoa:", "hang hoa", "suc cho:", "suc cho",
            "suc chua:", "suc chua", "cho hang:", "cho hang", "hang tren thu:", "hang tren thu",
            "cho:", "hang:"
        };
        for (int i = 0; i < labels.length; i++) {
            int p = s.indexOf(labels[i]);
            if (p < 0) continue;
            p += labels[i].length();
            while (p < s.length() && (s.charAt(p) == ' ' || s.charAt(p) == ':')) p++;
            int start = p;
            long value = 0;
            while (p < s.length() && s.charAt(p) >= '0' && s.charAt(p) <= '9') {
                value = value * 10 + s.charAt(p++) - '0';
                if (value > Integer.MAX_VALUE) return -1;
            }
            if (p > start && (p == s.length() || s.charAt(p) == ' ' || s.charAt(p) == '/' || s.charAt(p) == '\n' || s.charAt(p) == ')')) {
                return (int)value;
            }
        }
        int v = s.indexOf("vien");
        if (v > 0) {
            int end = v;
            while (end > 0 && s.charAt(end - 1) == ' ') end--;
            int start = end;
            while (start > 0 && s.charAt(start - 1) >= '0' && s.charAt(start - 1) <= '9') start--;
            if (start < end) {
                String before = s.substring(0, start).trim();
                if (before.indexOf("hp") < 0 && before.indexOf("mp") < 0 && before.indexOf("gia") < 0) {
                    long val = 0;
                    for (int i = start; i < end; i++) val = val * 10 + s.charAt(i) - '0';
                    if (val <= Integer.MAX_VALUE) return (int)val;
                }
            }
        }
        int slash = s.indexOf('/');
        if (slash > 0) {
            int end = slash;
            while (end > 0 && s.charAt(end - 1) == ' ') end--;
            int start = end;
            while (start > 0 && s.charAt(start - 1) >= '0' && s.charAt(start - 1) <= '9') start--;
            if (start < end) {
                String before = s.substring(0, start).trim();
                if (before.indexOf("hp") < 0 && before.indexOf("mp") < 0) {
                    long val = 0;
                    for (int i = start; i < end; i++) val = val * 10 + s.charAt(i) - '0';
                    if (val <= Integer.MAX_VALUE) return (int)val;
                }
            }
        }
        // Numeric cargo was handled above. Substring "0/" also matches
        // HP: 400000/400000 and must never authorize destroying an animal.
        if (contains(s, new String[]{"chua co hang", "khong cho hang", "thu chua cho hang"})) return 0;
        return -1;
    }

    public static boolean gem(String text, int gem) {
        String s = TradeStock.normalize(text);
        if (s.indexOf("ngoc trai") >= 0) return false;
        return gem == 0 ? s.indexOf("kim cuong") >= 0 : gem == 1 ? contains(s, new String[]{"rubi", "ruby", "riuby"}) : contains(s, new String[]{"saphia", "sapphire"});
    }

    public static int animalSpecies(String text) {
        if (text == null) return -1;
        String s = TradeStock.normalize(text).trim();
        if (s.length() == 0 || s.indexOf("ngua") >= 0 || s.indexOf("voi") >= 0) return -1;
        if (s.indexOf("lac da") >= 0) return 1;
        if (s.indexOf("lua") >= 0 && s.indexOf("rong lua") < 0 && s.indexOf("nhan lua") < 0) return 0;
        if (s.equals("bo") || contains(s, new String[]{
            "bo vang", "bo trang", "bo den", "bo rung", "bo buon",
            "con bo", "thu bo", "hanh trang bo", "thong tin bo"
        })) return 2;
        return -1;
    }

    public static boolean animal(String text, int animal) {
        String s = TradeStock.normalize(text);
        if (s.indexOf("trang") >= 0 || s.indexOf("den") >= 0) return false;
        if (s.indexOf(TradeStock.normalize(TradeConfig.ANIMALS[animal])) >= 0) return true;
        if (animal == 0) return s.indexOf("lua") >= 0 && (s.indexOf("vang") >= 0 || s.indexOf("buon") >= 0);
        if (animal == 1) return s.indexOf("lac da") >= 0 && (s.indexOf("vang") >= 0 || s.indexOf("buon") >= 0);
        if (animal == 2) return (s.indexOf("bo") >= 0 || s.indexOf("bo rung") >= 0) && (s.indexOf("vang") >= 0 || s.indexOf("buon") >= 0);
        return false;
    }

    public static boolean sell(String s) {
        if (s == null) return false;
        String norm = TradeStock.normalize(s);
        return contains(norm, new String[]{
            "ban hang", "ban da quy", "ban toan bo hang", "ban tat ca hang",
            "giao hang", "tra hang", "ban hang hoa", "ban toan bo", "ban tat ca",
            "muon ban", "ban voi gia"
        });
    }

    public static boolean recall(String s) {
        return contains(s, new String[]{"thu hoi thu", "cat thu", "thu thu buon", "cat thu buon", "huy thu", "huy con", "huy chuyen di buon"});
    }

    /** Whole-trip cancellation is not a cargo-preserving animal replacement. */
    public static boolean destroysTrip(String text) {
        String s=TradeStock.normalize(text);
        return contains(s,new String[]{"huy chuyen", "huy bo chuyen", "ket thuc chuyen"})
                || (s.indexOf("hang")>=0 || s.indexOf("da quy")>=0)
                    && contains(s,new String[]{"se bi mat", "se mat", "bi huy", "mat het", "mat toan bo"})
                    && !startTradeConfirmation(text);
    }

    public static boolean bought(String text) {
        if (text == null) return false;
        String s = TradeStock.normalize(text);
        if (contains(s, new String[]{"mua thanh cong", "da mua thanh cong", "mua thanh cong vat pham", "giao dich thanh cong"})) return true;
        if (s.indexOf("thanh cong") >= 0 && (s.indexOf("mua") >= 0 || s.indexOf("kim cuong") >= 0 || s.indexOf("rubi") >= 0 || s.indexOf("ruby") >= 0 || s.indexOf("saphia") >= 0)) return true;
        if (s.indexOf("nhan duoc") >= 0 && (s.indexOf("kim cuong") >= 0 || s.indexOf("rubi") >= 0 || s.indexOf("ruby") >= 0 || s.indexOf("saphia") >= 0 || s.indexOf("da quy") >= 0)) return true;
        if (s.indexOf("da mua") >= 0 && (s.indexOf("kim cuong") >= 0 || s.indexOf("rubi") >= 0 || s.indexOf("ruby") >= 0 || s.indexOf("saphia") >= 0)) return true;
        return false;
    }

    public static boolean sold(String s) {
        s=TradeStock.normalize(s);
        if (contains(s,new String[]{"khong", "chua", "that bai"})) return false;
        return contains(s, new String[]{
            "ban hang thanh cong", "ban thanh cong", "da ban het hang", "ban het hang",
            "giao hang thanh cong", "ban duoc"
        }) || s.indexOf("nhan duoc")>=0 && TradeEarnings.amount(s)>=0;
    }

    public static boolean isConfirmButton(String caption) {
        if (caption == null) return false;
        String s = TradeStock.normalize(caption).trim();
        return s.equals("ok") || s.equals("dong y") || s.equals("xac nhan") || s.equals("co")
                || s.equals("chap nhan") || s.equals("mua") || s.equals("ban") || s.equals("yes")
                || s.equals("nhan");
    }
}
