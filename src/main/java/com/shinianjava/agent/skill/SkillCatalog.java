package com.shinianjava.agent.skill;

import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;

/** Loads and validates the packaged bundles at startup by registered Skill ID. */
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

    public SkillCatalog(ResourceLoader loader) {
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
        skills = Map.copyOf(loaded);
    }

    public Set<String> ids() { return skills.keySet(); }

    public Bundle load(String id) {
        Bundle bundle = skills.get(id);
        if (bundle == null) throw new IllegalArgumentException("未登记的 Skill：" + id);
        return bundle;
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
            var descriptors = new ArrayList<LoadedSkill.Resource>();
            var text = new ArrayList<String>();
            var framed = new ByteArrayOutputStream();
            var frame = new DataOutputStream(framed);
            int total = 0;
            var files = new ArrayList<>(List.of("SKILL.md"));
            files.addAll(references);
            for (String name : files) {
                byte[] bytes;
                try (var input = loader.getResource("classpath:skills/" + id + "/" + name).getInputStream()) {
                    bytes = input.readNBytes(FILE_LIMIT + 1);
                }
                if (bytes.length == 0 || bytes.length > FILE_LIMIT || (total += bytes.length) > BUNDLE_LIMIT)
                    throw new IllegalArgumentException("Skill资源为空或超过预算");
                String content = decode(bytes);
                if (content.isBlank()) throw new IllegalArgumentException("Skill资源正文为空");
                text.add(content);
                descriptors.add(new LoadedSkill.Resource(name, digest(bytes), bytes.length));
                byte[] path = name.getBytes(StandardCharsets.UTF_8);
                frame.writeInt(path.length); frame.write(path); frame.writeInt(bytes.length); frame.write(bytes);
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
            if (!references.isEmpty()) {
                instructions += "\n\n# 已加载的格式参考\n\n" + String.join("\n\n", text.subList(1, text.size()));
            }
            var skill = new LoadedSkill(id, version, null, null, descriptors, digest(framed.toByteArray()), instructions);
            return new Bundle(skill, Collections.unmodifiableMap(new LinkedHashMap<>(metadata)));
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("内置Skill不可用：" + id, failure);
        }
    }
    private static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
