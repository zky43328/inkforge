package com.shinianjava.agent.skill;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Loads packaged bundles (classpath) plus an optional external directory of skills, validated at startup.
 * 外部技能：把 &lt;external-dir&gt;/&lt;skill-id&gt;/SKILL.md(+references/*.md) 放好，重启即接入，无需改代码/重打包，
 * 且复用与内置技能相同的严格校验（schema / name==id / version / SHA-256 完整性 / 体积预算）。
 */
@Component
public final class SkillCatalog {
    private static final String INDEX = "classpath:skills/catalog.txt";
    private static final int FILE_LIMIT = 65536, BUNDLE_LIMIT = 131072;
    private static final Pattern ID = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Pattern REFERENCE = Pattern.compile("references/[a-z0-9][a-z0-9._-]*\\.md");
    private static final Pattern FRONT = Pattern.compile("\\A---\\n(.*?)\\n---(?:\\n|\\z)", Pattern.DOTALL);

    public record Bundle(LoadedSkill skill, Map<?, ?> metadata) {
        public Object metadata(String name) { return metadata.get(name); }
    }

    private final Map<String, Bundle> skills;

    @Autowired
    public SkillCatalog(ResourceLoader loader, @Value("${skills.external-dir:data/skills}") String externalDir) {
        var loaded = new LinkedHashMap<String, Bundle>();
        try {
            for (String line : readText(loader, INDEX).lines().toList()) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var fields = line.strip().split("\\s+");
                String id = fields[0];
                var references = List.of(fields).subList(1, fields.length);
                if (!ID.matcher(id).matches() || references.stream().anyMatch(p -> !REFERENCE.matcher(p).matches())
                        || new HashSet<>(references).size() != references.size() || loaded.containsKey(id)) {
                    throw new IllegalArgumentException("无效或重复的 Skill 登记：" + line);
                }
                loaded.put(id, read(loader, id, references));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Skill 登记不可用：" + INDEX, e);
        }
        loadExternal(loaded, externalDir);
        skills = Map.copyOf(loaded);
    }

    /** 兼容旧用法/单测：只加载打包内置技能，不扫描外部目录。 */
    public SkillCatalog(ResourceLoader loader) {
        this(loader, null);
    }

    public Set<String> ids() { return skills.keySet(); }

    public Bundle load(String id) {
        Bundle bundle = skills.get(id);
        if (bundle == null) throw new IllegalArgumentException("未登记的 Skill：" + id);
        return bundle;
    }

    public static LoadedSkill readCustom(String id, String markdown) {
        if (id == null || id.length() > 64 || !ID.matcher(id).matches() || markdown == null)
            throw new IllegalArgumentException("请填写有效的 Skill ID 和 SKILL.md");
        try {
            return assemble(id, List.of("SKILL.md"), List.of(markdown.getBytes(StandardCharsets.UTF_8))).skill();
        } catch (org.yaml.snakeyaml.error.YAMLException failure) {
            throw new IllegalArgumentException("SKILL.md 开头的 YAML 格式无效", failure);
        }
    }

    private static void loadExternal(Map<String, Bundle> loaded, String externalDir) {
        if (externalDir == null || externalDir.isBlank()) return;
        Path dir = Path.of(externalDir);
        if (!Files.isDirectory(dir)) return;
        List<Path> subDirs;
        try (var stream = Files.list(dir)) {
            subDirs = stream.filter(Files::isDirectory).sorted().toList();
        } catch (IOException e) {
            throw new IllegalStateException("外部技能目录不可读：" + externalDir, e);
        }
        for (Path sub : subDirs) {
            String id = sub.getFileName().toString();
            if (!ID.matcher(id).matches()) throw new IllegalArgumentException("外部技能目录名非法：" + id);
            if (loaded.containsKey(id)) throw new IllegalArgumentException("外部技能与内置技能 ID 冲突：" + id);
            loaded.put(id, readExternal(sub, id));
        }
    }

    private static Bundle readExternal(Path dir, String id) {
        try {
            var references = new ArrayList<String>();
            Path refDir = dir.resolve("references");
            if (Files.isDirectory(refDir)) {
                try (var stream = Files.list(refDir)) {
                    stream.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".md"))
                            .map(p -> p.getFileName().toString()).sorted()
                            .forEach(name -> references.add("references/" + name));
                }
            }
            for (String reference : references) {
                if (!REFERENCE.matcher(reference).matches()) {
                    throw new IllegalArgumentException("外部技能引用路径非法：" + reference);
                }
            }
            var names = new ArrayList<String>(List.of("SKILL.md"));
            names.addAll(references);
            var datas = new ArrayList<byte[]>();
            for (String name : names) {
                Path file = dir.resolve(name);
                if (!Files.isRegularFile(file)) throw new IllegalArgumentException("外部技能缺少文件：" + name);
                datas.add(Files.readAllBytes(file));
            }
            return assemble(id, names, datas);
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("外部技能不可用：" + id, failure);
        }
    }

    private static String readText(ResourceLoader loader, String path) throws IOException {
        try (var input = loader.getResource(path).getInputStream()) {
            byte[] data = input.readNBytes(FILE_LIMIT + 1);
            if (data.length == 0 || data.length > FILE_LIMIT) throw new IllegalArgumentException("Skill 登记为空或超过预算");
            return decode(data);
        }
    }

    private static String decode(byte[] data) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString();
    }

    private static Bundle read(ResourceLoader loader, String id, List<String> references) {
        try {
            var names = new ArrayList<String>(List.of("SKILL.md"));
            names.addAll(references);
            var datas = new ArrayList<byte[]>();
            for (String name : names) {
                try (var input = loader.getResource("classpath:skills/" + id + "/" + name).getInputStream()) {
                    datas.add(input.readNBytes(FILE_LIMIT + 1));
                }
            }
            return assemble(id, names, datas);
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("内置Skill不可用：" + id, failure);
        }
    }

    private static Bundle assemble(String id, List<String> names, List<byte[]> datas) {
        var descriptors = new ArrayList<LoadedSkill.Resource>();
        var text = new ArrayList<String>();
        var framed = new ByteArrayOutputStream();
        try (var frame = new DataOutputStream(framed)) {
            int total = 0;
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                byte[] bytes = datas.get(i);
                if (bytes.length == 0 || bytes.length > FILE_LIMIT || (total += bytes.length) > BUNDLE_LIMIT)
                    throw new IllegalArgumentException("Skill资源为空或超过预算");
                String content = decode(bytes);
                if (content.isBlank()) throw new IllegalArgumentException("Skill资源正文为空");
                text.add(content);
                descriptors.add(new LoadedSkill.Resource(name, digest(bytes), bytes.length));
                byte[] path = name.getBytes(StandardCharsets.UTF_8);
                frame.writeInt(path.length);
                frame.write(path);
                frame.writeInt(bytes.length);
                frame.write(bytes);
            }
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        String entry = text.get(0).replace("\r\n", "\n");
        var match = FRONT.matcher(entry);
        if (!match.find() || entry.substring(match.end()).isBlank())
            throw new IllegalArgumentException("缺少Skill元数据或方法正文");
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(20);
        options.setCodePointLimit(FILE_LIMIT);
        Object raw = new Yaml(new SafeConstructor(options)).load(match.group(1));
        if (!(raw instanceof Map<?, ?> root) || !root.keySet().equals(Set.of("name", "description", "metadata"))
                || !id.equals(root.get("name")) || !(root.get("description") instanceof String description)
                || description.isBlank() || !(root.get("metadata") instanceof Map<?, ?> metadata)
                || !(metadata.get("version") instanceof String version)
                || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"))
            throw new IllegalArgumentException("Skill元数据与登记不一致");
        String instructions = text.get(0);
        if (names.size() > 1) {
            instructions += "\n\n# 已加载的格式参考\n\n" + String.join("\n\n", text.subList(1, text.size()));
        }
        var applies = applies(metadata);
        var skill = new LoadedSkill(id, version, null, null, descriptors, digest(framed.toByteArray()), instructions, applies);
        return new Bundle(skill, Collections.unmodifiableMap(new LinkedHashMap<>(metadata)));
    }

    /** 适用环节：metadata.applies 可选；缺省表示通用（所有环节都注入）；非法/空/重复则拒绝。 */
    private static final Set<String> APPLIES = Set.of("outline", "chapter", "opening", "hook", "style");

    private static List<String> applies(Map<?, ?> metadata) {
        if (!metadata.containsKey("applies")) return List.of();
        if (!(metadata.get("applies") instanceof List<?> list) || list.isEmpty())
            throw new IllegalArgumentException("Skill 的 metadata.applies 必须是非空的环节数组");
        var out = new ArrayList<String>();
        for (Object item : list) {
            if (!(item instanceof String stage) || !APPLIES.contains(stage))
                throw new IllegalArgumentException("Skill 的 metadata.applies 含非法环节：" + item);
            if (out.contains(stage)) throw new IllegalArgumentException("Skill 的 metadata.applies 环节重复：" + stage);
            out.add(stage);
        }
        return List.copyOf(out);
    }

    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
