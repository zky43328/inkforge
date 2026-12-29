package com.shinianjava.application.studio;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.agent.context.StudioTurnResources;
import com.shinianjava.agent.mcp.HttpMcpTransport;
import com.shinianjava.agent.mcp.McpClient;
import com.shinianjava.agent.mcp.McpTool;
import com.shinianjava.agent.mcp.McpToolExecutor;
import com.shinianjava.agent.skill.LoadedSkill;
import com.shinianjava.agent.skill.SkillCatalog;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.writing.work.WorkService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Private configuration for the local author's Studio. Each work grants individual tools. */
@Service
public final class StudioCapabilityService {
    private static final JsonMapper JSON = new JsonMapper();
    private static final WorkOptions EMPTY = new WorkOptions(List.of(), List.of());
    private static final long MAX_FILE_BYTES = 4L * 1024 * 1024;
    private final Path file;
    private final SkillCatalog installed;
    private final WorkService works;
    private Document data;

    public record CustomSkill(String id, String markdown) {}
    public record SkillOption(String id, String version, List<String> applies, String markdown) {}
    public record ServerInput(String id, String name, String endpoint) {}
    public record Server(String id, String name, String endpoint, List<McpTool> tools) {}
    public record Grant(String serverId, String toolName) {}
    public record WorkOptions(List<String> skills, List<Grant> tools, String lengthMode) {
        public WorkOptions(List<String> skills, List<Grant> tools) { this(skills, tools, "short"); }
    }
    /** 篇幅：short=短篇（召回走字面、省 embedding）；long=长篇（召回可走语义向量）。缺省 short。 */
    public static String normalizeLengthMode(String mode) { return "long".equalsIgnoreCase(mode) ? "long" : "short"; }
    public record Catalog(List<SkillOption> skills, List<Server> servers) {}
    public record Document(Map<String, CustomSkill> skills, Map<String, Server> servers,
                           Map<String, WorkOptions> workOptions) {}

    public StudioCapabilityService(SkillCatalog installed, WorkService works,
            @Value("${studio.capabilities-file:${storage.snapshot-file:data/writing-snapshot.json}.capabilities.json}") String path) {
        this.installed = installed;
        this.works = works;
        file = Path.of(path).toAbsolutePath().normalize();
        data = load();
    }

    public synchronized Catalog catalog() {
        var skills = new LinkedHashMap<String, SkillOption>();
        installed.ids().stream().sorted().forEach(id -> {
            var entry = installed.load(id);
            skills.put(id, new SkillOption(id, entry.skill().version(), entry.skill().applies(), null));
        });
        data.skills().values().stream().sorted(Comparator.comparing(CustomSkill::id)).forEach(entry -> {
            var skill = SkillCatalog.readCustom(entry.id(), entry.markdown());
            skills.put(entry.id(), new SkillOption(entry.id(), skill.version(), skill.applies(), entry.markdown()));
        });
        return new Catalog(List.copyOf(skills.values()),
                data.servers().values().stream().sorted(Comparator.comparing(Server::name)).toList());
    }

    public synchronized Catalog saveSkill(CustomSkill input) {
        var skill = validateSkill(input);
        var previous = data.skills().get(skill.skillId());
        if (previous != null && !input.equals(previous)
                && SkillCatalog.readCustom(previous.id(), previous.markdown()).version().equals(skill.version())) {
            throw conflict("修改 Skill 内容时请更新 metadata.version");
        }
        var skills = new HashMap<>(data.skills());
        skills.put(skill.skillId(), input);
        save(new Document(skills, data.servers(), data.workOptions()));
        return catalog();
    }

    public Server probe(ServerInput input) {
        var endpoint = validateServer(input);
        try (var client = open(endpoint)) {
            var tools = client.listTools().stream()
                    .filter(McpTool::readOnly)
                    .filter(tool -> tool.name() != null && tool.name().matches("[A-Za-z0-9_.-]{1,64}"))
                    .filter(tool -> tool.inputSchema().length() <= 8192)
                    .filter(tool -> tool.description() == null || tool.description().length() <= 1200)
                    .limit(40).toList();
            if (tools.stream().map(McpTool::name).distinct().count() != tools.size())
                throw bad("MCP 服务返回重复的工具名称");
            return new Server(input.id(), input.name().trim(), endpoint.toString(), tools);
        } catch (ResponseStatusException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "连接失败，请核对 MCP 地址和 Streamable HTTP 服务状态");
        }
    }

    public Catalog saveServer(ServerInput input) {
        Server previous;
        synchronized (this) { previous = input == null || input.id() == null ? null : data.servers().get(input.id()); }
        var discovered = probe(input);
        if (discovered.tools().isEmpty()) throw bad("此服务没有声明只读的工具");
        synchronized (this) {
            if (input.id() != null && (previous == null || !previous.equals(data.servers().get(input.id()))))
                throw conflict("MCP 服务已更新，请刷新后重新保存");
            String id = input.id() == null ? UUID.randomUUID().toString() : input.id();
            var server = new Server(id, discovered.name(), discovered.endpoint(), discovered.tools());
            var servers = new HashMap<>(data.servers());
            servers.put(id, server);
            var options = new HashMap<>(data.workOptions());
            if (previous != null && (!previous.endpoint().equals(server.endpoint()) || !previous.tools().equals(server.tools()))) {
                options.replaceAll((work, value) -> new WorkOptions(value.skills(),
                        value.tools().stream().filter(grant -> !id.equals(grant.serverId())).toList(), value.lengthMode()));
            }
            save(new Document(data.skills(), servers, options));
            return catalog();
        }
    }

    public synchronized Catalog deleteSkill(String id) {
        if (id == null || id.isBlank()) throw bad("请指定要删除的 Skill");
        if (installed.ids().contains(id)) throw bad("内置 Skill 不可删除");
        if (!data.skills().containsKey(id)) throw conflict("Skill 不存在或已被删除");
        var skills = new HashMap<>(data.skills());
        skills.remove(id);
        var options = new HashMap<>(data.workOptions());
        options.replaceAll((work, value) -> new WorkOptions(value.skills().stream().filter(skill -> !id.equals(skill)).toList(), value.tools(), value.lengthMode()));
        save(new Document(skills, data.servers(), options));
        return catalog();
    }

    public synchronized Catalog deleteServer(String id) {
        if (id == null || id.isBlank()) throw bad("请指定要删除的 MCP 服务");
        if (!data.servers().containsKey(id)) throw conflict("MCP 服务不存在或已被删除");
        var servers = new HashMap<>(data.servers());
        servers.remove(id);
        var options = new HashMap<>(data.workOptions());
        options.replaceAll((work, value) -> new WorkOptions(value.skills(),
                value.tools().stream().filter(grant -> !id.equals(grant.serverId())).toList(), value.lengthMode()));
        save(new Document(data.skills(), servers, options));
        return catalog();
    }

    public WorkOptions options(String workId) {
        works.getById(workId);
        synchronized (this) { return data.workOptions().getOrDefault(workId, EMPTY); }
    }

    public WorkOptions setOptions(String workId, WorkOptions options) {
        works.getById(workId);
        synchronized (this) {
            if (options == null || options.tools() == null || options.tools().size() > 8)
                throw bad("请选择有效的作品能力，最多启用 8 个只读工具");
            for (var skillId : options.skills()) loadSkill(skillId);
            for (var grant : options.tools()) findTool(data, grant);
            var normalized = new WorkOptions(options.skills().stream().distinct().toList(),
                    options.tools().stream().distinct().toList(), normalizeLengthMode(options.lengthMode()));
            var all = new HashMap<>(data.workOptions());
            if (normalized.equals(EMPTY)) all.remove(workId); else all.put(workId, normalized);
            save(new Document(data.skills(), data.servers(), all));
            return normalized;
        }
    }

    public synchronized StudioTurnResources resources(String workId, StudioTurnResources.DocumentReference reference) {
        var options = data.workOptions().getOrDefault(workId, EMPTY);
        var selectedSkills = options.skills().stream().map(this::loadSkill).toList();
        var executors = new LinkedHashMap<String, ToolExecutor>();
        for (var grant : options.tools()) {
            var server = data.servers().get(grant.serverId());
            var tool = findTool(data, grant);
            String name = "mcp_" + StudioTurnResources.toolId(server.id(), tool.name());
            executors.put(name, new ToolExecutor() {
                @Override public ToolDefinition definition() {
                    return new ToolDefinition(name, server.name() + " / " + tool.name() + "。"
                            + Objects.toString(tool.description(), "") + "。只传入完成查询所需的公开信息。",
                            tool.inputSchema());
                }

                @Override public Result execute(String arguments) {
                    checkGrant(workId, grant, server);
                    try (var client = open(URI.create(server.endpoint()))) {
                        if (!client.listTools().contains(tool)) return new Result("MCP_CHANGED", "{\"status\":\"MCP_CHANGED\"}");
                        checkGrant(workId, grant, server);
                        return new McpToolExecutor(client, tool).execute(arguments);
                    } catch (ResponseStatusException revoked) {
                        throw revoked;
                    } catch (RuntimeException failure) {
                        return new Result("MCP_ERROR", "{\"status\":\"MCP_ERROR\"}");
                    }
                }
            });
        }
        var names = new LinkedHashMap<String, String>();
        options.tools().forEach(grant -> {
            var server = data.servers().get(grant.serverId());
            names.put("mcp_" + StudioTurnResources.toolId(server.id(), grant.toolName()), server.name() + " / " + grant.toolName());
        });
        return new StudioTurnResources(reference, selectedSkills, executors, names);
    }

    private synchronized void checkGrant(String workId, Grant grant, Server server) {
        if (!data.workOptions().getOrDefault(workId, EMPTY).tools().contains(grant)
                || !server.equals(data.servers().get(grant.serverId())))
            throw conflict("作品的 MCP 授权已变化，请重新发起对话");
    }

    private static McpClient open(URI endpoint) {
        var client = new McpClient(new HttpMcpTransport(endpoint));
        try {
            client.initialize("2025-06-18");
            return client;
        } catch (RuntimeException failure) {
            client.close();
            throw failure;
        }
    }

    private LoadedSkill validateSkill(CustomSkill input) {
        if (input == null || input.id() == null || installed.ids().contains(input.id()))
            throw bad("请使用独立的自定义 Skill ID");
        try { return SkillCatalog.readCustom(input.id(), input.markdown()); }
        catch (IllegalArgumentException failure) { throw bad(failure.getMessage()); }
    }

    private LoadedSkill loadSkill(String id) {
        var custom = data.skills().get(id);
        if (custom != null) return SkillCatalog.readCustom(id, custom.markdown());
        if (installed.ids().contains(id)) return installed.load(id).skill();
        throw bad("选中的 Skill 不存在");
    }

    private static McpTool findTool(Document doc, Grant grant) {
        if (grant == null || grant.serverId() == null || grant.toolName() == null)
            throw bad("无效的 MCP 工具配置");
        var server = doc.servers().get(grant.serverId());
        if (server == null) throw bad("选中的 MCP 服务不存在");
        return server.tools().stream().filter(tool -> tool.readOnly() && tool.name().equals(grant.toolName()))
                .findFirst().orElseThrow(() -> bad("选中的工具不存在或未声明只读"));
    }

    private static URI validateServer(ServerInput input) {
        if (input == null || input.name() == null || input.name().isBlank() || input.name().length() > 60
                || input.endpoint() == null || input.endpoint().length() > 512)
            throw bad("请填写服务名称和完整 MCP 地址");
        try {
            var uri = URI.create(input.endpoint().trim());
            String host = uri.getHost();
            boolean loopback = "127.0.0.1".equals(host) || "[::1]".equals(host) || "localhost".equalsIgnoreCase(host);
            if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !("https".equalsIgnoreCase(uri.getScheme()) || loopback && "http".equalsIgnoreCase(uri.getScheme())))
                throw new IllegalArgumentException();
            return uri;
        } catch (IllegalArgumentException failure) {
            throw bad("请输入 HTTPS 或本机 HTTP 的 MCP 地址，不含凭据、查询参数或片段");
        }
    }

    private Document load() {
        if (!Files.exists(file)) return new Document(Map.of(), Map.of(), Map.of());
        try {
            if (Files.size(file) > MAX_FILE_BYTES) throw new IOException();
            return JSON.readValue(Files.readAllBytes(file), Document.class);
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("拾念能力配置无法读取，请检查文件");
        }
    }

    private void save(Document next) {
        Path temporary = null;
        try {
            byte[] bytes = JSON.writeValueAsBytes(next);
            if (bytes.length > MAX_FILE_BYTES) throw bad("本机能力配置已达到容量上限");
            Files.createDirectories(file.getParent());
            temporary = Files.createTempFile(file.getParent(), "studio-capabilities-", ".tmp");
            Files.write(temporary, bytes);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            data = next;
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "能力配置未能保存，请检查本机目录权限");
        } finally {
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
        }
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
