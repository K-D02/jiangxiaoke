package cn.jxut.jiangxiaoke;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * WebView 里 {@code <input type="file">} 的选文件逻辑。
 *
 * 页面（请假表单、eteams 附件）把 accept 写成 {@code "image/*,.pdf"} 这种混合形式，
 * 既可能给 MIME 也可能给扩展名，还可能是空数组。这套规则单独抽出来，
 * 一是 {@link WebActivity#onShowFileChooser} 只负责「起界面、收结果」，
 * 二是纯逻辑能直接写单测，不用起模拟器。
 */
public final class UploadPicker {

    /** 交给系统文件选择器的兜底类型 */
    public static final String ANY = "*/*";

    /** 常见扩展名。不查 MimeTypeMap：不同 ROM 上它的表不一样，单测也跑不稳。 */
    private static final String[][] EXT = {
            {"jpg", "image/jpeg"}, {"jpeg", "image/jpeg"}, {"png", "image/png"},
            {"gif", "image/gif"}, {"webp", "image/webp"}, {"bmp", "image/bmp"},
            {"heic", "image/heic"}, {"heif", "image/heif"},
            {"pdf", "application/pdf"},
            {"doc", "application/msword"},
            {"docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"},
            {"xls", "application/vnd.ms-excel"},
            {"xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"},
            {"ppt", "application/vnd.ms-powerpoint"},
            {"pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"},
            {"txt", "text/plain"}, {"csv", "text/csv"}, {"json", "application/json"},
            {"zip", "application/zip"}, {"rar", "application/x-rar-compressed"},
            {"7z", "application/x-7z-compressed"},
            {"mp4", "video/mp4"}, {"mov", "video/quicktime"},
            {"mp3", "audio/mpeg"}, {"m4a", "audio/mp4"}, {"wav", "audio/wav"},
            {"amr", "audio/amr"}, {"aac", "audio/aac"}
    };

    private UploadPicker() {
    }

    /**
     * 把页面的 accept 列表整理成 {@link Intent#EXTRA_MIME_TYPES} 能用的数组。
     *
     * 归一化规则：
     * <ul>
     *   <li>空、只有空白 → {@code *}{@code /*}（不能返回空数组，否则选择器什么都能选但也可能崩溃）；</li>
     *   <li>含 {@code *}{@code /*} → 直接退化成「任意文件」，因为混进具体类型反而会把范围收窄；</li>
     *   <li>{@code .pdf} 这种扩展名按上面的表换成 MIME，认不出来的丢掉；</li>
     *   <li>去重、小写。</li>
     * </ul>
     */
    public static String[] mimeTypes(String[] accept) {
        if (accept == null || accept.length == 0) {
            return new String[]{ANY};
        }
        List<String> out = new ArrayList<>();
        for (String raw : accept) {
            if (raw == null) {
                continue;
            }
            for (String token : raw.split(",")) {
                String s = token.trim().toLowerCase(Locale.US);
                if (s.isEmpty()) {
                    continue;
                }
                if (ANY.equals(s)) {
                    // 有一个「全都要」，再叠加具体类型就自相矛盾了
                    return new String[]{ANY};
                }
                if (s.startsWith(".")) {
                    s = s.substring(1);
                }
                String mime;
                if (s.indexOf('/') > 0) {
                    mime = s;                 // 本来就是 image/png 这种
                } else if ("*".equals(s)) {
                    return new String[]{ANY};
                } else {
                    mime = mimeOfExtension(s); // ".pdf"、也容忍页面写成裸的 "jpg"
                }
                if (mime != null && !out.contains(mime)) {
                    out.add(mime);
                }
            }
        }
        if (out.isEmpty()) {
            return new String[]{ANY};
        }
        return out.toArray(new String[0]);
    }

    private static String mimeOfExtension(String ext) {
        for (String[] pair : EXT) {
            if (pair[0].equals(ext)) {
                return pair[1];
            }
        }
        return null;
    }

    /**
     * 构造文件选择 Intent。
     *
     * 用 {@code ACTION_OPEN_DOCUMENT} 而不是 {@code GET_CONTENT}：前者给的是能长期读的
     * content:// 授权（文件可能不在本机，是网盘/相册云图），后者只有临时读权限，
     * WebView 真正去读流的时候授权可能已经过期，表现就是「选完没反应、附件加不上」。
     */
    public static Intent build(String[] accept, boolean allowMultiple) {
        String[] mimes = mimeTypes(accept);
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        if (mimes.length == 1) {
            i.setType(mimes[0]);
        } else {
            // OPEN_DOCUMENT 不支持多段 type，只能 */* + EXTRA_MIME_TYPES 收窄
            i.setType(ANY);
            i.putExtra(Intent.EXTRA_MIME_TYPES, mimes);
        }
        if (allowMultiple) {
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return i;
    }

    /**
     * 把选择结果整理成 WebView 要的 Uri 数组。
     *
     * 单选时结果在 {@code getData()}，多选时在 {@code getClipData()}（部分机型两者都填），
     * 所以先取 ClipData 再补 Data，别只看一个。
     */
    public static Uri[] collect(Intent data) {
        if (data == null) {
            return new Uri[0];
        }
        List<Uri> out = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null && !out.contains(u)) {
                    out.add(u);
                }
            }
        }
        Uri one = data.getData();
        if (one != null && !out.contains(one)) {
            out.add(one);
        }
        return out.toArray(new Uri[0]);
    }
}
