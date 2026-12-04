package com.wxxm.domain.device;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static com.wxxm.domain.device.DeviceKind.*;

public final class DeviceModelCatalog {
    private record Entry(String brand, String model, DeviceKind kind, String alias) {
        Entry(String brand, String model, DeviceKind kind) {
            this(brand, model, kind, null);
        }
    }

    public record Match(int count, DeviceKind deviceKind) {}

    private static final List<Entry> MODELS = List.of(
            new Entry("apple", "iphone 13", PHONE), new Entry("apple", "iphone 14", PHONE),
            new Entry("apple", "iphone 15", PHONE), new Entry("apple", "iphone 15 pro", PHONE),
            new Entry("apple", "ipad air 5", TABLET), new Entry("apple", "ipad pro 11", TABLET),
            new Entry("apple", "ipad pro 12.9", TABLET),
            new Entry("apple", "macbook air m2", LAPTOP), new Entry("apple", "macbook pro 14", LAPTOP),
            new Entry("huawei", "matepad 11", TABLET), new Entry("huawei", "mate 60 pro", PHONE),
            new Entry("huawei", "matebook 14", LAPTOP), new Entry("lenovo", "thinkpad x1 carbon", LAPTOP),
            new Entry("samsung", "galaxy s23", PHONE), new Entry("samsung", "galaxy tab s9", TABLET),
            new Entry("microsoft", "surface pro 8", TABLET, "surface pro"),
            new Entry("microsoft", "surface pro 9", TABLET, "surface pro"),
            new Entry("framework", "framework 13", LAPTOP), new Entry("fairphone", "fairphone 4", PHONE));

    private DeviceModelCatalog() {}

    public static Match match(String brand, String model) {
        String key = brandKey(brand);
        String name = normalize(model);
        List<Entry> matches = MODELS.stream()
                .filter(entry -> entry.brand.equals(key) && (entry.model.equals(name) || name.equals(entry.alias))).toList();
        return new Match(matches.size(), matches.size() == 1 ? matches.get(0).kind : null);
    }

    public static DeviceKind structureKind(DeviceKind confirmed, String brand, String model) {
        return confirmed != null ? confirmed : match(brand, model).deviceKind();
    }

    public static boolean sameModel(String brand, String model, String otherBrand, String otherModel) {
        return Objects.equals(brandKey(brand), brandKey(otherBrand))
                && Objects.equals(normalize(model), normalize(otherModel));
    }

    private static String brandKey(String brand) {
        return switch (normalize(brand)) {
            case "苹果", "apple 苹果" -> "apple";
            case "华为", "华为 huawei" -> "huawei";
            case "联想", "联想 lenovo" -> "lenovo";
            case "三星", "三星 samsung" -> "samsung";
            case "微软", "微软 microsoft" -> "microsoft";
            default -> normalize(brand);
        };
    }

    private static String normalize(String text) {
        return text == null ? "" : text.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
