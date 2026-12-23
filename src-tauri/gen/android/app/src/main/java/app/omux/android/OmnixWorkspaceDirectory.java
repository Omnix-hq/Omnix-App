package app.omux.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;

final class OmnixWorkspaceDirectory {
    static final String ORIGIN = "https://www.omni-x.co.in";
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    record Session(String token, long expiresAt) {
        boolean valid() { return expiresAt > System.currentTimeMillis(); }
    }

    record Space(String id, String name, String parentID) {}
    record Item(String id, String title, String status, String url, String repository) {}
    record Project(String space, boolean active, java.util.Set<String> tasks, java.util.Set<String> issues) {
        boolean hasWork() { return !tasks.isEmpty() || !issues.isEmpty(); }
        boolean assigned(String kind, String id) {
            return ("Tasks".equals(kind) ? tasks : issues).contains(id);
        }
    }

    static Project project(JSONArray links, String id) throws JSONException {
        for (int i = 0; i < links.length(); i++) {
            JSONObject link = links.getJSONObject(i);
            if (link.getString("project_id").equalsIgnoreCase(id)) {
                return new Project(link.getString("workspace_id"), link.optBoolean("active"), ids(link.getJSONArray("task_ids")),
                        ids(link.getJSONArray("issue_ids")));
            }
        }
        return new Project("", false, java.util.Set.of(), java.util.Set.of());
    }

    private static java.util.Set<String> ids(JSONArray array) throws JSONException {
        var set = new java.util.HashSet<String>();
        for (int i = 0; i < array.length(); i++) set.add(array.getString(i));
        return set;
    }

    JSONArray links(Session session) throws IOException, JSONException {
        return read(session, "/omux/links", null);
    }

    Project link(Session session, String id) throws IOException, JSONException {
        if (!identifier(id)) throw new IOException("This computer needs an Omux update.");
        return project(links(session), id);
    }

    void change(Session session, String project, String previous, String space,
                String kind, String item, boolean assign) throws IOException, JSONException {
        if (!identifier(project)) throw new IOException("This computer needs an Omux update.");
        var body = new JSONObject().put("workspace_id", space.isEmpty() ? JSONObject.NULL : space);
        if (!previous.isEmpty()) body.put("previous_id", previous);
        if (item != null) body.put("kind", kind).put("item_id", item).put("assigned", assign);
        JSONObject response = new JSONObject(exchange(session, "/omux/links/" + project, null, body));
        if (!space.isEmpty() && (!space.equalsIgnoreCase(response.optString("workspace_id"))
                || !project.equalsIgnoreCase(response.optString("project_id")))) {
            throw new IOException("Couldn’t confirm this project link. Refresh and try again.");
        }
    }

    static boolean identifier(String value) {
        return value.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    }

    List<Space> spaces(Session session) throws IOException, JSONException {
        return decodeSpaces(read(session, "/workspaces", null));
    }

    static List<Space> decodeSpaces(JSONArray source) {
        var result = new LinkedHashMap<String, Space>();
        appendSpaces(result, source, "", 0);
        return new ArrayList<>(result.values());
    }

    private static void appendSpaces(LinkedHashMap<String, Space> result, JSONArray source, String parent, int depth) {
        if (depth > 20) return;
        for (int index = 0; index < source.length(); index++) {
            JSONObject item = source.optJSONObject(index);
            if (item == null) continue;
            String id = item.optString("id").toLowerCase(java.util.Locale.ROOT);
            String name = item.optString("name").strip();
            String suppliedParent = item.optString("parent_workspace_id", "").toLowerCase(java.util.Locale.ROOT);
            String parentID = identifier(suppliedParent) ? suppliedParent : parent;
            if (!identifier(id) || name.isEmpty() || id.equals(parentID)) continue;
            if (result.putIfAbsent(id, new Space(id, name, parentID)) != null) continue;
            JSONArray children = item.optJSONArray("subspaces");
            if (children != null) appendSpaces(result, children, id, depth + 1);
        }
    }

    List<Item> items(Session session, Space space, String kind) throws IOException, JSONException {
        if (!identifier(space.id())) throw new IllegalArgumentException("Invalid workspace");
        String resource = switch (kind) {
            case "Tasks" -> "tasks";
            case "Decisions" -> "decisions";
            case "Initiatives" -> "initiatives";
            case "GitHub" -> "issues";
            default -> throw new IllegalArgumentException("Unknown review view");
        };
        String path = "GitHub".equals(kind) ? "/integrations/github/issues?workspace_id=" + space.id()
                : "/workspaces/" + space.id() + "/" + resource;
        JSONArray response = read(session, path, space.id());
        var items = new ArrayList<Item>();
        for (int index = 0; index < response.length(); index++) {
            JSONObject data = response.optJSONObject(index);
            if (data == null || !space.id().equalsIgnoreCase(data.optString("workspace_id"))) continue;
            String title = data.optString("title").strip();
            if (title.isEmpty()) continue;
            String id = data.optString("id");
            boolean github = "GitHub".equals(kind);
            String repository = github ? data.optString("repository_full_name") : "";
            String url = github ? githubIssueURL(data, repository)
                    : identifier(id) ? ORIGIN + "/" + resource + "?id=" + id : "";
            String status = github ? data.optString("state") : data.optString("status");
            if (identifier(id)) items.add(new Item(id, title, status, url, repository));
        }
        return items;
    }

    static String githubIssueURL(JSONObject issue, String repository) {
        String url = issue.optString("html_url");
        if (!url.isBlank()) return url;
        long number = issue.optLong("issue_number", issue.optLong("number"));
        return number > 0 && repository.matches("[A-Za-z0-9-]+/[A-Za-z0-9_.-]+")
                ? "https://github.com/" + repository + "/issues/" + number : "";
    }

    static final class LinksUnavailable extends IOException {}

    static final class LinkError extends IOException {
        LinkError(String message) { super(message); }
    }

    private JSONArray read(Session session, String path, String space) throws IOException, JSONException {
        return new JSONArray(exchange(session, path, space, null));
    }

    private String exchange(Session session, String path, String space, JSONObject body) throws IOException, JSONException {
        if (!session.valid()) throw new IOException("Open Omnix and sign in again to refresh workspace access.");
        var request = (HttpsURLConnection) URI.create(ORIGIN + "/api" + path).toURL().openConnection();
        try {
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(8_000);
            request.setReadTimeout(8_000);
            request.setRequestProperty("Authorization", "Bearer " + session.token());
            request.setRequestProperty("Accept", "application/json");
            if (space != null) request.setRequestProperty("X-Omnix-Workspace", space);
            if (body != null) {
                byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
                request.setRequestMethod("POST");
                request.setRequestProperty("Content-Type", "application/json");
                request.setDoOutput(true);
                request.setFixedLengthStreamingMode(data.length);
                try (var stream = request.getOutputStream()) { stream.write(data); }
            }
            int status = request.getResponseCode();
            if (status == 404 && path.equals("/omux/links")) throw new LinksUnavailable();
            if (body != null && status == 403) throw new LinkError("Free accounts can use two super spaces. Unlink a space or upgrade.");
            if (status == 409) throw new LinkError("This project changed or is full. Refresh it and try again.");
            if (status == 401 || status == 403) throw new IOException("Omnix account access changed. Open Omnix to check your sign-in.");
            if (status == 204 && body == null) return "[]";
            if (status != 200) throw new IOException("Omnix couldn’t load this view. Try again.");
            try (var input = request.getInputStream()) {
                var output = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (output.size() + count > MAX_RESPONSE_BYTES) throw new IOException("This workspace response is too large.");
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { request.disconnect(); }
    }
}
