package com.haosky.meal.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haosky.meal.common.ApiException;
import com.haosky.meal.storage.StorageService;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class RecipeImportService {
    private static final int MAX_HTML_BYTES = 2 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_STEPS = 50;
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    private static final Pattern NUMBERED_STEP = Pattern.compile("(?:^|\\s)(\\d{1,2})[.、]\\s*");
    private static final Set<String> RENDERER_FALLBACK_CODES = Set.of("RECIPE_SITE_REJECTED", "RECIPE_FETCH_FAILED");
    private final ObjectMapper json;
    private final HttpClient http;
    private final String rendererUrl;
    private final StorageService storage;

    @Autowired
    public RecipeImportService(ObjectMapper json, StorageService storage, @Value("${meal.recipe-renderer-url:}") String rendererUrl) {
        this.json = json;
        this.storage = storage;
        this.rendererUrl = rendererUrl == null ? "" : rendererUrl.trim();
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    RecipeImportService(ObjectMapper json) {
        this.json = json;
        this.storage = null;
        this.rendererUrl = "";
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public ImportResult importRecipe(String value) {
        URI source = validateSource(value);
        String html;
        try {
            html = fetch(source, 0);
        } catch (ApiException exception) {
            if (!shouldUseRenderer(exception)) throw exception;
            html = fetchRendered(source);
        }
        ImportResult result = parseHtml(html, source);
        if (result.steps().isEmpty()) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "RECIPE_STEPS_NOT_FOUND", "没有从该页面识别到制作步骤，请确认链接内容后重试");
        return localizeStepImages(result);
    }

    ImportResult parseHtml(String html, URI source) {
        Document document = Jsoup.parse(html, source.toString());
        List<ImportedStep> steps = new ArrayList<>();
        List<ImportedIngredient> ingredients = new ArrayList<>();
        String title = "";
        String description = "";
        String tips = "";
        String coverImageUrl = "";
        for (Element script : document.select("script[type=application/ld+json]")) {
            try {
                JsonNode recipe = findRecipe(json.readTree(script.data()));
                if (recipe == null) continue;
                title = text(recipe.get("name"));
                description = multiline(recipe.get("description"), 3000);
                coverImageUrl = image(recipe.get("image"));
                collectJsonIngredients(recipe.get("recipeIngredient"), ingredients);
                collectInstructions(recipe.get("recipeInstructions"), steps);
                if (!steps.isEmpty()) break;
            } catch (Exception ignored) {
                // 单个结构化数据块损坏时继续尝试页面中的其他菜谱数据。
            }
        }
        if (steps.isEmpty()) collectHtmlSteps(document, steps);
        else attachHtmlStepImages(document, steps);
        List<ImportedIngredient> htmlIngredients = collectHtmlIngredients(document);
        if (!htmlIngredients.isEmpty()) ingredients = htmlIngredients;
        Element tipsElement = document.selectFirst(".tip-container .tip");
        if (tipsElement != null) tips = cleanMultiline(tipsElement.text(), 5000);
        if (title.isBlank()) {
            Element heading = document.selectFirst("h1.page-title, h1[itemprop=name], h1");
            title = heading == null ? "外部菜谱" : clean(heading.text(), 120);
        }
        if (coverImageUrl.isBlank()) {
            Element cover = document.selectFirst("meta[property=og:image]");
            coverImageUrl = cover == null ? "" : cover.attr("content");
        }
        List<ImportedStep> normalized = new ArrayList<>();
        for (int index = 0; index < Math.min(steps.size(), MAX_STEPS); index++) {
            ImportedStep step = steps.get(index);
            String instruction = clean(step.instruction(), 1000);
            if (instruction.isBlank()) continue;
            String stepTitle = clean(step.title(), 120);
            normalized.add(new ImportedStep(stepTitle.isBlank() ? "步骤 " + (normalized.size() + 1) : stepTitle, instruction, 300, step.mediaUrl()));
        }
        return new ImportResult(source.toString(), title, description, tips, coverImageUrl, ingredients, normalized, 0, 0);
    }

    private ImportResult localizeStepImages(ImportResult result) {
        if (storage == null) return result;
        Map<String, String> localized = new HashMap<>();
        List<ImportedStep> steps = new ArrayList<>();
        int downloaded = 0;
        int failed = 0;
        String coverImageUrl = result.coverImageUrl();
        if (!coverImageUrl.isBlank()) {
            try {
                coverImageUrl = downloadImage(coverImageUrl, 0);
                downloaded += 1;
            } catch (ApiException exception) {
                failed += 1;
            }
        }
        for (ImportedStep step : result.steps()) {
            String mediaUrl = step.mediaUrl();
            if (!mediaUrl.isBlank()) {
                if (localized.containsKey(mediaUrl)) {
                    mediaUrl = localized.get(mediaUrl);
                } else {
                    try {
                        String storedUrl = downloadImage(mediaUrl, 0);
                        localized.put(mediaUrl, storedUrl);
                        mediaUrl = storedUrl;
                        downloaded += 1;
                    } catch (ApiException exception) {
                        failed += 1;
                    }
                }
            }
            steps.add(new ImportedStep(step.title(), step.instruction(), step.durationSeconds(), mediaUrl));
        }
        return new ImportResult(result.sourceUrl(), result.title(), result.description(), result.tips(), coverImageUrl, result.ingredients(), steps, downloaded, failed);
    }

    private String downloadImage(String value, int redirects) {
        if (redirects > MAX_REDIRECTS) throw new ApiException(HttpStatus.BAD_GATEWAY, "IMAGE_REDIRECT_FAILED", "步骤图片跳转次数过多");
        URI uri = validateImageSource(value);
        validatePublicAddress(uri);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/138.0 Safari/537.36")
                .header("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8")
                .header("Referer", "https://www.xiachufang.com/")
                .GET().build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream input = response.body()) {
                if (response.statusCode() >= 300 && response.statusCode() < 400) {
                    String location = response.headers().firstValue("Location").orElseThrow(() -> new ApiException(HttpStatus.BAD_GATEWAY, "IMAGE_REDIRECT_FAILED", "步骤图片返回了无效跳转"));
                    return downloadImage(uri.resolve(location).toString(), redirects + 1);
                }
                if (response.statusCode() < 200 || response.statusCode() >= 300) throw new ApiException(HttpStatus.BAD_GATEWAY, "IMAGE_FETCH_FAILED", "步骤图片下载失败");
                String contentType = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].trim().toLowerCase();
                String suffix = switch (contentType) {
                    case "image/jpeg" -> ".jpg";
                    case "image/png" -> ".png";
                    case "image/webp" -> ".webp";
                    default -> throw new ApiException(HttpStatus.BAD_GATEWAY, "INVALID_IMAGE_CONTENT", "步骤图片格式不受支持");
                };
                byte[] content = input.readNBytes(MAX_IMAGE_BYTES + 1);
                if (content.length > MAX_IMAGE_BYTES) throw new ApiException(HttpStatus.BAD_GATEWAY, "IMAGE_TOO_LARGE", "步骤图片超过 10MB");
                return storage.upload("recipe-step" + suffix, contentType, content.length, new ByteArrayInputStream(content));
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "IMAGE_FETCH_FAILED", "步骤图片下载失败");
        }
    }

    private URI validateImageSource(String value) {
        try {
            URI uri = URI.create(value == null ? "" : value.trim());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
            boolean validHost = host.equals("chuimg.com") || host.endsWith(".chuimg.com");
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !validHost || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "INVALID_IMAGE_URL", "步骤图片地址不受支持");
            }
            return uri;
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "INVALID_IMAGE_URL", "步骤图片地址格式不正确");
        }
    }

    private String fetch(URI uri, int redirects) {
        if (redirects > MAX_REDIRECTS) throw new ApiException(HttpStatus.BAD_REQUEST, "TOO_MANY_REDIRECTS", "菜谱链接跳转次数过多");
        validatePublicAddress(uri);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/138.0 Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Referer", "https://www.xiachufang.com/")
                .GET().build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream input = response.body()) {
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    String location = response.headers().firstValue("Location").orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REDIRECT", "菜谱链接返回了无效跳转"));
                    URI target = validateSource(uri.resolve(location).toString());
                    return fetch(target, redirects + 1);
                }
                if (status == 404) throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_SITE_REJECTED", "菜谱网站限制了普通程序访问，正在尝试浏览器导入");
                if (status == 403 || status == 429) throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_SITE_REJECTED", "下厨房暂时拒绝访问该页面，请稍后重试");
                if (status < 200 || status >= 300) throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_FETCH_FAILED", "菜谱页面访问失败（" + status + "）");
                String contentType = response.headers().firstValue("Content-Type").orElse("");
                if (!contentType.toLowerCase().contains("text/html")) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RECIPE_CONTENT", "链接返回的不是菜谱页面");
                byte[] content = input.readNBytes(MAX_HTML_BYTES + 1);
                if (content.length > MAX_HTML_BYTES) throw new ApiException(HttpStatus.BAD_REQUEST, "RECIPE_PAGE_TOO_LARGE", "菜谱页面内容过大，无法导入");
                return new String(content, java.nio.charset.StandardCharsets.UTF_8);
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_FETCH_FAILED", "菜谱页面连接失败，请稍后重试");
        }
    }

    private String fetchRendered(URI source) {
        if (rendererUrl.isBlank()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_SITE_REJECTED", "菜谱网站限制了自动访问，当前环境未启用浏览器导入服务");
        }
        try {
            URI endpoint = URI.create(rendererUrl.endsWith("/") ? rendererUrl + "render" : rendererUrl + "/render");
            String body = json.writeValueAsString(Map.of("url", source.toString()));
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(40))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body, java.nio.charset.StandardCharsets.UTF_8))
                    .build();
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream input = response.body()) {
                byte[] content = input.readNBytes(MAX_HTML_BYTES + 1);
                if (content.length > MAX_HTML_BYTES) throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_PAGE_TOO_LARGE", "浏览器返回的菜谱页面内容过大");
                JsonNode rendered = json.readTree(content);
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_RENDER_FAILED", "浏览器导入菜谱失败，请稍后重试");
                }
                validateSource(text(rendered.get("finalUrl")));
                String html = text(rendered.get("html"));
                if (html.isBlank()) throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_RENDER_FAILED", "浏览器没有返回可解析的菜谱页面");
                return html;
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_RENDER_FAILED", "浏览器导入服务连接失败，请稍后重试");
        }
    }

    boolean shouldUseRenderer(ApiException exception) {
        return RENDERER_FALLBACK_CODES.contains(exception.code());
    }

    private URI validateSource(String value) {
        try {
            URI uri = URI.create(value == null ? "" : value.trim());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
            boolean validHost = host.equals("xiachufang.com") || host.equals("www.xiachufang.com");
            boolean validPath = uri.getPath() != null && uri.getPath().matches("/recipe/[0-9]+/?");
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !validHost || !validPath || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RECIPE_URL", "仅支持 https://www.xiachufang.com/recipe/数字/ 格式的菜谱链接");
            }
            return uri;
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RECIPE_URL", "菜谱链接格式不正确");
        }
    }

    private void validatePublicAddress(URI uri) {
        try {
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "UNSAFE_RECIPE_URL", "菜谱链接指向了不允许访问的地址");
                }
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_HOST_UNAVAILABLE", "无法解析菜谱网站地址");
        }
    }

    private JsonNode findRecipe(JsonNode node) {
        if (node == null) return null;
        if (node.isArray()) {
            for (JsonNode item : node) {
                JsonNode found = findRecipe(item);
                if (found != null) return found;
            }
        }
        if (node.isObject()) {
            if (isRecipeType(node.get("@type"))) return node;
            JsonNode graph = node.get("@graph");
            if (graph != null) return findRecipe(graph);
        }
        return null;
    }

    private boolean isRecipeType(JsonNode type) {
        if (type == null) return false;
        if (type.isTextual()) return "Recipe".equalsIgnoreCase(type.asText());
        if (type.isArray()) for (JsonNode item : type) if ("Recipe".equalsIgnoreCase(item.asText())) return true;
        return false;
    }

    private void collectInstructions(JsonNode node, List<ImportedStep> steps) {
        if (node == null || steps.size() >= MAX_STEPS) return;
        if (node.isArray()) {
            for (JsonNode item : node) collectInstructions(item, steps);
            return;
        }
        if (node.isTextual()) {
            collectInstructionText(node.asText(), steps);
            return;
        }
        if (!node.isObject()) return;
        JsonNode children = node.get("itemListElement");
        if (children != null) {
            collectInstructions(children, steps);
            return;
        }
        addStep(steps, text(node.get("name")), text(node.get("text")), image(node.get("image")));
    }

    private void collectInstructionText(String value, List<ImportedStep> steps) {
        String instruction = value == null ? "" : value.trim();
        Matcher matcher = NUMBERED_STEP.matcher(instruction);
        List<Integer> starts = new ArrayList<>();
        List<Integer> contents = new ArrayList<>();
        while (matcher.find()) {
            starts.add(matcher.start());
            contents.add(matcher.end());
        }
        if (starts.size() < 2) {
            addStep(steps, "", instruction, "");
            return;
        }
        for (int index = 0; index < starts.size() && steps.size() < MAX_STEPS; index++) {
            int end = index + 1 < starts.size() ? starts.get(index + 1) : instruction.length();
            addStep(steps, "", instruction.substring(contents.get(index), end), "");
        }
    }

    private void collectJsonIngredients(JsonNode node, List<ImportedIngredient> ingredients) {
        if (node == null || !node.isArray()) return;
        Pattern amountFirst = Pattern.compile("^([\\d.一二三四五六七八九十半少适若约]+\\s*(?:个|瓣|勺|克|g|kg|毫升|ml|片|根|粒|斤|两|杯|茶匙|汤匙)?)\\s*(.+)$", Pattern.CASE_INSENSITIVE);
        for (JsonNode item : node) {
            String value = clean(item.asText(""), 300);
            if (value.isBlank()) continue;
            Matcher matcher = amountFirst.matcher(value);
            if (matcher.matches()) ingredients.add(new ImportedIngredient(clean(matcher.group(2), 120), clean(matcher.group(1), 120)));
            else ingredients.add(new ImportedIngredient(value, ""));
        }
    }

    private List<ImportedIngredient> collectHtmlIngredients(Document document) {
        List<ImportedIngredient> ingredients = new ArrayList<>();
        for (Element row : document.select(".ings tr")) {
            Element nameElement = row.selectFirst(".name, td:first-child");
            Element amountElement = row.selectFirst(".unit, td:nth-child(2)");
            String name = nameElement == null ? "" : clean(nameElement.text(), 120);
            String amount = amountElement == null ? "" : clean(amountElement.text(), 120);
            if (!name.isBlank()) ingredients.add(new ImportedIngredient(name, amount));
            if (ingredients.size() >= 100) break;
        }
        return ingredients;
    }

    private void collectHtmlSteps(Document document, List<ImportedStep> steps) {
        for (Element element : document.select(".steps li, ol.steps li, [itemprop=recipeInstructions] li, .steps .step")) {
            Element text = element.selectFirst(".text, [itemprop=text], p");
            String instruction = text == null ? element.ownText() : text.text();
            Element image = element.selectFirst("img");
            String mediaUrl = image == null ? "" : firstNonBlank(image.absUrl("data-src"), image.absUrl("src"), image.attr("data-src"), image.attr("src"));
            addStep(steps, "", instruction, mediaUrl);
            if (steps.size() >= MAX_STEPS) break;
        }
    }

    private void attachHtmlStepImages(Document document, List<ImportedStep> steps) {
        List<String> mediaUrls = new ArrayList<>();
        for (Element element : document.select(".steps .step, .steps li")) {
            Element image = element.selectFirst("img");
            if (image == null) continue;
            String mediaUrl = firstNonBlank(image.absUrl("data-src"), image.absUrl("src"), image.attr("data-src"), image.attr("src"));
            if (!mediaUrl.isBlank() && !mediaUrl.startsWith("data:")) mediaUrls.add(mediaUrl);
        }
        for (int index = 0; index < Math.min(steps.size(), mediaUrls.size()); index++) {
            ImportedStep step = steps.get(index);
            if (step.mediaUrl().isBlank()) steps.set(index, new ImportedStep(step.title(), step.instruction(), step.durationSeconds(), mediaUrls.get(index)));
        }
    }

    private void addStep(List<ImportedStep> steps, String title, String instruction, String mediaUrl) {
        String cleaned = clean(instruction, 1000);
        if (!cleaned.isBlank() && steps.size() < MAX_STEPS) steps.add(new ImportedStep(title, cleaned, 300, mediaUrl == null ? "" : mediaUrl));
    }

    private String image(JsonNode node) {
        if (node == null) return "";
        if (node.isTextual()) return node.asText();
        if (node.isArray() && !node.isEmpty()) return image(node.get(0));
        if (node.isObject()) return firstNonBlank(text(node.get("url")), text(node.get("contentUrl")));
        return "";
    }

    private String text(JsonNode node) { return node == null || node.isNull() ? "" : node.asText(""); }
    private String multiline(JsonNode node, int max) {
        return cleanMultiline(text(node), max);
    }
    private String cleanMultiline(String raw, int max) {
        String value = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        value = value.replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n");
        return value.length() <= max ? value : value.substring(0, max);
    }
    private String firstNonBlank(String... values) { for (String value : values) if (value != null && !value.isBlank()) return value; return ""; }
    private String clean(String value, int max) { String normalized = value == null ? "" : value.replaceAll("\\s+", " ").trim(); return normalized.length() <= max ? normalized : normalized.substring(0, max); }

    public record ImportResult(String sourceUrl, String title, String description, String tips, String coverImageUrl, List<ImportedIngredient> ingredients, List<ImportedStep> steps, int downloadedImageCount, int failedImageCount) {}
    public record ImportedIngredient(String name, String amount) {}
    public record ImportedStep(String title, String instruction, int durationSeconds, String mediaUrl) {}
}
