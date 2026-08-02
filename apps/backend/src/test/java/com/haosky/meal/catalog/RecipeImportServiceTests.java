package com.haosky.meal.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haosky.meal.common.ApiException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RecipeImportServiceTests {
    private final RecipeImportService importer = new RecipeImportService(new ObjectMapper());

    @Test
    void parsesRecipeJsonLdAndNestedSections() {
        String html = """
                <html><head><script type="application/ld+json">
                {"@context":"https://schema.org","@type":"Recipe","name":"番茄炒蛋",
                 "recipeInstructions":[
                   {"@type":"HowToStep","name":"处理食材","text":"番茄切块，鸡蛋打散。","image":"https://i2.chuimg.com/step-1.jpg"},
                   {"@type":"HowToSection","name":"烹饪","itemListElement":[
                     {"@type":"HowToStep","text":"先炒鸡蛋并盛出。"},
                     {"@type":"HowToStep","text":"炒软番茄后加入鸡蛋。"}
                   ]}
                 ]}
                </script></head><body></body></html>
                """;
        RecipeImportService.ImportResult result = importer.parseHtml(html, URI.create("https://www.xiachufang.com/recipe/100000001/"));
        assertThat(result.title()).isEqualTo("番茄炒蛋");
        assertThat(result.steps()).hasSize(3);
        assertThat(result.steps().getFirst().title()).isEqualTo("处理食材");
        assertThat(result.steps().getFirst().mediaUrl()).isEqualTo("https://i2.chuimg.com/step-1.jpg");
        assertThat(result.steps()).allMatch(step -> step.durationSeconds() == 300);
    }

    @Test
    void fallsBackToLegacyStepHtml() {
        String html = """
                <html><body><h1 class="page-title">家常豆腐</h1><ol class="steps">
                  <li><p class="text">豆腐切块。</p><img data-src="https://i2.chuimg.com/tofu-1.jpg"></li>
                  <li><p class="text">煎至两面金黄。</p></li>
                </ol></body></html>
                """;
        RecipeImportService.ImportResult result = importer.parseHtml(html, URI.create("https://www.xiachufang.com/recipe/100000002/"));
        assertThat(result.title()).isEqualTo("家常豆腐");
        assertThat(result.steps()).extracting(RecipeImportService.ImportedStep::instruction).containsExactly("豆腐切块。", "煎至两面金黄。");
        assertThat(result.steps().getFirst().mediaUrl()).isEqualTo("https://i2.chuimg.com/tofu-1.jpg");
    }

    @Test
    void splitsNumberedTextInstructionsFromXiachufang() {
        String html = """
                <html><head><script type="application/ld+json">
                {"@type":"Recipe","name":"虎皮青椒","recipeInstructions":"1.调好酱汁。 2.青椒煎出虎皮。 3.倒入料汁收汁。"}
                </script></head></html>
                """;
        RecipeImportService.ImportResult result = importer.parseHtml(html, URI.create("https://www.xiachufang.com/recipe/107173081/"));
        assertThat(result.steps()).extracting(RecipeImportService.ImportedStep::instruction)
                .containsExactly("调好酱汁。", "青椒煎出虎皮。", "倒入料汁收汁。");
    }

    @Test
    void treatsSyntheticNotFoundAsRendererFallback() {
        ApiException blocked = new ApiException(HttpStatus.BAD_GATEWAY, "RECIPE_SITE_REJECTED", "网站限制了普通程序访问");
        assertThat(importer.shouldUseRenderer(blocked)).isTrue();
    }

    @Test
    void attachesRenderedStepImagesToJsonLdInstructions() {
        String html = """
                <html><head><script type="application/ld+json">
                {"@type":"Recipe","name":"带图菜谱","recipeInstructions":"1.准备食材。 2.完成烹饪。"}
                </script></head><body><div class="steps">
                  <div class="step"><img src="https://i2.chuimg.com/step-1.jpg"><p>准备食材。</p></div>
                  <div class="step"><img src="https://i2.chuimg.com/step-2.jpg"><p>完成烹饪。</p></div>
                </div></body></html>
                """;
        RecipeImportService.ImportResult result = importer.parseHtml(html, URI.create("https://www.xiachufang.com/recipe/100000003/"));
        assertThat(result.steps()).extracting(RecipeImportService.ImportedStep::mediaUrl)
                .containsExactly("https://i2.chuimg.com/step-1.jpg", "https://i2.chuimg.com/step-2.jpg");
    }

    @Test
    void importsDescriptionAndIngredientTable() {
        String html = """
                <html><head><script type="application/ld+json">
                {"@type":"Recipe","name":"红烧仔排","description":"酱香浓郁，适合配米饭。","recipeIngredient":["500g仔排"],"recipeInstructions":"焯水后烧制。"}
                </script></head><body><div class="ings"><table>
                  <tr><td class="name">仔排</td><td class="unit">500g</td></tr>
                  <tr><td class="name">冰糖</td><td class="unit">约15~20g</td></tr>
                </table></div></body></html>
                """;
        RecipeImportService.ImportResult result = importer.parseHtml(html, URI.create("https://www.xiachufang.com/recipe/100000004/"));
        assertThat(result.description()).isEqualTo("酱香浓郁，适合配米饭。");
        assertThat(result.ingredients()).containsExactly(
                new RecipeImportService.ImportedIngredient("仔排", "500g"),
                new RecipeImportService.ImportedIngredient("冰糖", "约15~20g"));
    }

    @Test
    void importsTipsFromTipContainer() {
        String html = """
                <html><body><div class="tip-container"><h2>小贴士</h2><div class="tip">火候要小<br>出锅前再收汁。</div></div></body></html>
                """;
        RecipeImportService.ImportResult result = importer.parseHtml(html, URI.create("https://www.xiachufang.com/recipe/100000005/"));
        assertThat(result.tips()).contains("火候要小", "出锅前再收汁");
    }
}
