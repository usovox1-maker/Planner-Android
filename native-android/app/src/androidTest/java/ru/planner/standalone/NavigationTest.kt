package ru.planner.standalone

import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private fun click(text: String) {
        val destination = listOf("План","Покупки","Заметки","Рецепты","Ещё").indexOf(text)
        if(destination >= 0 && compose.onAllNodesWithTag("nav-$destination").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithTag("nav-$destination").performClick()
        else compose.onNode(hasText(text) and hasClickAction()).performClick()
    }
    private fun field(label: String, value: String) =
        compose.onNode(hasText(label) and hasSetTextAction()).performTextInput(value)
    private fun capture(name: String) {
        compose.waitForIdle()
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val ui = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        val bitmap = ui.takeScreenshot() ?: return
        try {
            val pipes = ui.executeShellCommandRw("mkdir -p /sdcard/Download/planner-tests; cat > /sdcard/Download/planner-tests/$name.png")
            pipes[0].close()
            android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { bitmap.recycle() }
    }
    @Test fun actualEmulatorWindowMatchesRequestedResolution() {
        val expected = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("expectedResolution") ?: return
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val bounds = compose.activity.windowManager.currentWindowMetrics.bounds
            org.junit.Assert.assertEquals(expected, "${bounds.width()}x${bounds.height()}")
        }
    }
    @Test fun menuAndTrashNavigate() {
        click("Ещё")
        click("Корзина")
        compose.onNodeWithText("Записи хранятся 30 дней").assertExists()
    }
    @Test fun taskEditorAndVoiceControl() {
        compose.onNodeWithTag("quick-add").performClick()
        compose.onAllNodesWithTag("voice-input").onFirst().assertExists()
        val title = "Тестовая задача " + System.nanoTime()
        field("Название",title)
        compose.activityRule.scenario.recreate()
        compose.onNode(hasText("Название") and hasSetTextAction()).assertTextContains(title)
        click("Сохранить")
        compose.waitUntil(15000){compose.onAllNodes(hasText("Название") and hasSetTextAction()).fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithTag("plan-tasks").performScrollToNode(hasText(title))
        compose.onNodeWithText(title).assertExists()
        capture("task-created")
        click(title)
        compose.onNode(hasText("Название") and hasSetTextAction()).performTextReplacement(title + " изменена")
        click("Сохранить")
        compose.waitUntil(15000){compose.onAllNodes(hasText("Название") and hasSetTextAction()).fetchSemanticsNodes().isEmpty()}
        compose.waitUntil(10000) { compose.onAllNodesWithText(title + " изменена").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Поиск").performClick()
        field("Поиск по приложению", title)
        compose.waitUntil(10000) { compose.onAllNodesWithText(title + " изменена").fetchSemanticsNodes().isNotEmpty() }
        click(title + " изменена")
        click("Открыть раздел")
        compose.waitUntil(10000){compose.onAllNodesWithText("Редактирование").fetchSemanticsNodes().isNotEmpty()}
        compose.onNode(hasText("Название") and hasSetTextAction()).assertTextContains(title+" изменена")
        click("Отмена")
        compose.onNodeWithTag("plan-tasks").performScrollToIndex(0)
        compose.onNodeWithText("Поиск задач").assertDoesNotExist()
        compose.onNodeWithTag("plan-tasks").performScrollToNode(hasText(title+" изменена"))
        compose.onNodeWithText(title+" изменена").assertIsDisplayed()
    }
    @Test fun shoppingQuickAddCreatesListAndProduct() {
        click("Покупки")
        val name = "Тестовый продукт " + System.nanoTime()
        val controls = if(compose.onAllNodesWithTag("shopping-controls").fetchSemanticsNodes().isNotEmpty()) "shopping-controls" else "shopping-products"
        compose.onNodeWithTag(controls).performScrollToNode(hasTestTag("purchase-inline-add"))
        field("Что купить?",name)
        compose.onNodeWithText("Кол-во").assertDoesNotExist()
        compose.onNodeWithText("Куплено:",substring=true).assertDoesNotExist()
        compose.onNodeWithTag("purchase-inline-add").performClick()
        val dao=PlannerDb.get(compose.activity).shopping()
        val today=java.time.LocalDate.now().toString()
        compose.waitUntil(10000) { kotlinx.coroutines.runBlocking { dao.itemsForDay(today).first().any { it.title==name && it.quantity=="1" } } }
        compose.onNodeWithTag("shopping-products").performScrollToNode(hasText(name,substring=true))
        compose.onNodeWithText(name,substring=true).assertExists()
        capture("shopping-created")
    }
    @Test fun noteEditorAndRecipeImportDialog() {
        click("Заметки")
        compose.onNodeWithText("Фильмы").assertDoesNotExist()
        compose.onNodeWithText("Новая папка").assertDoesNotExist()
        compose.onNodeWithText("Все заметки").assertDoesNotExist()
        click("Новая заметка")
        compose.onNodeWithTag("quick-add").assertDoesNotExist()
        val title = "Заметка " + System.nanoTime()
        field("Заголовок",title)
        field("Текст","Текст проверки")
        click("Сохранить")
        compose.waitUntil(10000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        capture("note-created")
        click("Рецепты")
        compose.onNodeWithTag("recipe-add-menu").performClick()
        click("Импорт по ссылке")
        compose.onNodeWithText("Импорт рецепта по ссылке").assertExists()
        click("Отмена")
        compose.onNodeWithTag("recipe-add-menu").performClick()
        click("Новый рецепт вручную")
        click("Отмена")
        compose.onNodeWithTag("recipe-add-menu").assertExists()
    }
    @Test fun movieAndBirthdayEditorsCancel() {
        click("Ещё")
        click("Фильмы")
        click("Добавить")
        compose.onAllNodesWithTag("voice-input").onFirst().assertExists()
        click("Отмена")
        click("Назад")
        click("Дни рождения")
        click("Добавить день рождения")
        field("Имя", "Тест")
        click("Отмена")
        click("Назад")
        click("Резервная копия")
        compose.onNode(hasText("Создать копию") and hasClickAction()).assertIsNotEnabled()
        click("Назад")
        click("Настройки оформления")
        click("Тёмная")
        compose.onNodeWithText("Системная").assertDoesNotExist()
        click("Светлая")
        click("Назад")
        click("Цикл · защищённый раздел")
        compose.onNodeWithText("PIN-код").assertExists()
    }
    @Test fun planViewsAndStoreScreen() {
        click("План")
        click("Неделя")
        compose.onNodeWithText("План на неделю").assertExists()
        click("Месяц")
        compose.onNodeWithText("• задачи   ◆ дни рождения   ▣ покупки").assertExists()
        compose.onNodeWithText("Добавить дело").assertDoesNotExist()
        compose.onNodeWithTag("quick-add").assertDoesNotExist()
        click("День")
        compose.onNodeWithTag("plan-tasks").performScrollToNode(hasText("По часам"))
        click("По часам")
        compose.onNodeWithTag("plan-tasks").performScrollToNode(hasText("09:00"))
        compose.onNodeWithText("09:00").assertExists()
        click("Покупки")
        compose.waitUntil(10000){compose.activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0}
        click("План")
        compose.waitUntil(10000){compose.activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0}
    }
    @Test fun datedShoppingItemsVisibleAndEditableInPlan() {
        val title="Покупка на дату "+System.nanoTime()
        val db=PlannerDb.get(compose.activity)
        val today=java.time.LocalDate.now().toString()
        kotlinx.coroutines.runBlocking { db.shopping().addDailyProducts(today,listOf(Ingredient(title,"2","шт."))) }
        click("План")
        click("День")
        val tag=if(compose.onAllNodesWithTag("plan-purchases").fetchSemanticsNodes().isNotEmpty())"plan-purchases" else "plan-tasks"
        compose.onNodeWithTag(tag).performScrollToNode(hasText(title,substring=true))
        compose.onNodeWithText(title,substring=true).assertExists()
        compose.onNode(hasText(title,substring=true) and hasClickAction()).performClick()
        compose.waitUntil(10000){kotlinx.coroutines.runBlocking{db.shopping().itemsForDay(today).first().any{it.title==title&&it.bought}}}
        compose.onNodeWithTag("plan-tasks").assertExists()
        compose.onNodeWithTag("shopping-products").assertDoesNotExist()
    }
    @Test fun movieQuickAddAndViewSwitch() {
        click("Ещё")
        click("Фильмы")
        compose.onNodeWithText("Все фильмы").assertDoesNotExist()
        compose.onNodeWithText("Новый жанр").assertDoesNotExist()
        compose.onNodeWithTag("movie-import-link").assertIsDisplayed()
        compose.onNodeWithTag("movie-search-online").assertIsDisplayed()
        compose.onNodeWithTag("movie-add").assertIsDisplayed()
        click("Галерея")
        click("Список")
        click("Добавить")
        compose.onNodeWithText("Карточка фильма").assertExists()
        click("Отмена")
    }
    @Test fun bundledFilmCardShowsPosterAndDetails() {
        click("Ещё")
        click("Фильмы")
        field("Поиск фильмов", "Crime 101")
        compose.waitUntil(15000) {
            compose.onAllNodesWithContentDescription("Постер фильма").fetchSemanticsNodes().isNotEmpty()
        }
        capture("bundled-movie-list")
        compose.onNode(hasText("Crime 101") and hasClickAction() and !hasSetTextAction()).performClick()
        compose.onNodeWithText("Редактировать").assertExists()
        compose.onAllNodesWithContentDescription("Постер фильма").onFirst().assertExists()
        capture("bundled-movie-detail")
    }

    @Test fun movieImportActionIsVisibleAndValidatesLink() {
        click("Ещё")
        click("Фильмы")
        compose.onNodeWithTag("movie-import-link").assertIsDisplayed().performClick()
        compose.onNodeWithText("Импорт фильма по ссылке").assertExists()
        compose.onNode(hasText("Импортировать") and hasClickAction()).assertIsNotEnabled()
        field("Ссылка на фильм", "https://en.wikipedia.org/wiki/Inception")
        compose.onNode(hasText("Импортировать") and hasClickAction()).assertIsEnabled()
        capture("movie-import-dialog")
        click("Отмена")
    }

    @Test fun recipeTransfersSelectedIngredientsAndMergesQuantities() {
        val db = PlannerDb.get(compose.activity)
        val id = java.util.UUID.randomUUID().toString()
        val title = "Тест переноса " + id.take(8)
        val other = "Другой рецепт " + id.take(8)
        val today=java.time.LocalDate.now().toString()
        val product="Мука "+id.take(8)
        val listId=kotlinx.coroutines.runBlocking {
            db.recipes().save(Recipe(id, null, title, "$product; 500; г\nСоль; 2; г", "Смешать", "", "", "", ""))
            db.shopping().addRecipeIngredients(today,other,listOf(Ingredient(product,"1","кг")))
        }
        click("Рецепты")
        val listing = compose.onNodeWithTag("recipe-list")
        field("Поиск рецептов",title)
        listing.performScrollToNode(hasTestTag("recipe-card-$id"))
        compose.onNodeWithTag("recipe-card-$id").performClick()
        compose.onNodeWithTag("recipe-detail").performScrollToNode(hasTestTag("recipe-transfer-$id"))
        compose.onNodeWithTag("recipe-transfer-$id").performClick()
        val dialog = compose.onNodeWithTag("transfer-dialog-list")
        compose.onNodeWithTag("transfer-date").assertExists()
        compose.onNodeWithText("Создать новый список").assertDoesNotExist()
        dialog.performScrollToNode(hasTestTag("transfer-ingredient-1"))
        compose.onNodeWithTag("transfer-ingredient-1").assertIsOn().performClick()
        compose.onNodeWithTag("transfer-ingredient-1").assertIsOff()
        capture("recipe-transfer")
        click("Добавить")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Открыть покупки").fetchSemanticsNodes().isNotEmpty() }
        click("Закрыть")
        val result = kotlinx.coroutines.runBlocking { db.shopping().snapshot(listId).single { it.title==product } }
        org.junit.Assert.assertEquals("1.5", result.quantity)
        org.junit.Assert.assertEquals("кг", result.unit)
        org.junit.Assert.assertEquals(setOf(other,title),decodeRecipeSources(result.recipeSources).toSet())
        compose.onNodeWithTag("recipe-detail").performScrollToNode(hasText("Изменить"))
        click("Изменить")
        compose.onNodeWithTag("quick-add").assertDoesNotExist()
        compose.onNodeWithTag("editor-transfer").assertIsDisplayed().performClick()
        click("Добавить")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Открыть покупки").fetchSemanticsNodes().isNotEmpty() }
        click("Открыть покупки")
        compose.waitUntil(10000){compose.onAllNodesWithTag("shopping-products").fetchSemanticsNodes().isNotEmpty()}
        org.junit.Assert.assertTrue(kotlinx.coroutines.runBlocking { db.shopping().snapshot(listId).any { it.title=="Соль" && title in decodeRecipeSources(it.recipeSources) } })
        kotlinx.coroutines.runBlocking {
            val tomorrow=java.time.LocalDate.now().plusDays(1).toString()
            val separate=db.shopping().addRecipeIngredients(tomorrow,title,listOf(Ingredient(product)))
            org.junit.Assert.assertNotEquals(listId,separate)
            db.shopping().addIngredients(listId,listOf(Ingredient(product,"1","кг")))
            org.junit.Assert.assertEquals(2,db.shopping().snapshot(listId).count{it.title==product})
            org.junit.Assert.assertTrue(db.shopping().snapshot(listId).any{it.title==product && decodeRecipeSources(it.recipeSources).isEmpty()})
        }
    }

    @Test fun appearanceUsesAppThemeAndFivePercentSteps() {
        click("Ещё")
        compose.onNode(hasText("Настройки оформления") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Системная").assertDoesNotExist()
        val prefs = compose.activity.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
        click("Тёмная")
        compose.waitUntil(10000) { prefs.getString("theme", "") == "dark" }
        click("Светлая")
        compose.waitUntil(10000) { prefs.getString("theme", "") == "light" }
        val before = prefs.getInt("scale", 100)
        val plus = before < 150
        click(if(plus) "+" else "−")
        compose.waitUntil(10000) { prefs.getInt("scale", 100) == before + (if(plus) 5 else -5) }
        click(if(plus) "−" else "+")
        compose.waitUntil(10000) { prefs.getInt("scale", 100) == before }
        click("Назад")
    }
    @Test fun lightThemeHasBlackTextAndGreenActionContrast() {
        val colors = plannerColors(false)
        val black = androidx.compose.ui.graphics.Color(0xFF171D1B)
        listOf(colors.onBackground, colors.onSurface, colors.onSurfaceVariant,
            colors.onPrimaryContainer, colors.onSecondaryContainer, colors.onTertiaryContainer).forEach {
            org.junit.Assert.assertEquals(black, it)
        }
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color(0xFF005B4E),colors.primary)
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color(0xFFF6F3EC),colors.background)
        org.junit.Assert.assertEquals(androidx.compose.ui.text.font.FontWeight.Medium, plannerTypography(false).bodyLarge.fontWeight)
        org.junit.Assert.assertTrue((colors.onPrimary.luminance() + .05f) / (plannerActionColor(colors).luminance() + .05f) >= 4.5f)
    }
    @Test fun darkThemeUsesApprovedAccentAndReadableActionText() {
        val colors = plannerColors(true)
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color(0xFF087F77), plannerActionColor(colors))
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color(0xFF102C30), colors.background)
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color(0xFF1C3C40), colors.surface)
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color(0xFFF0F5F4), colors.onBackground)
        org.junit.Assert.assertTrue((colors.onSecondary.luminance() + .05f) / (plannerActionColor(colors).luminance() + .05f) >= 4.5f)
    }

    @Test fun chesterRecipeShowsBundledPhotoInGalleryAndDetails() {
        val context = compose.activity
        val catalog = org.json.JSONObject(context.assets.open("chester/catalog.json").bufferedReader().use { it.readText() })
        val entry = catalog.getJSONArray("recipes").getJSONObject(0)
        val id = entry.getString("id")
        val title = entry.getString("title")
        click("Рецепты")
        val prefs = context.getSharedPreferences("chester_catalog", android.content.Context.MODE_PRIVATE)
        compose.waitUntil(60000) { prefs.getBoolean("bundled_photos_v1", false) }
        field("Поиск рецептов", title)
        compose.onNodeWithTag("recipe-list").performScrollToNode(hasTestTag("recipe-card-$id"))
        compose.waitUntil(15000) {
            compose.onAllNodesWithContentDescription("Главное фото: $title", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Главное фото: $title", useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasTestTag("recipe-card-$id") and hasClickAction()).performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithContentDescription("Фото рецепта").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Фото рецепта").assertIsDisplayed()
        compose.onNodeWithTag("recipe-detail").assertExists()
    }

    @Test fun saucePhotosAreLinkedAndShowCredits() {
        val context = compose.activity
        val dao = PlannerDb.get(context).recipes()
        val prefs = context.getSharedPreferences("chester_catalog", android.content.Context.MODE_PRIVATE)
        click("Рецепты")
        compose.waitUntil(60000) { prefs.getBoolean("bundled_sauce_photos_v1", false) }
        val entry = kotlinx.coroutines.runBlocking { dao.recipeById("chester-sauce-01") }!!
        org.junit.Assert.assertEquals(entry.id, entry.photo)
        org.junit.Assert.assertTrue(java.io.File(context.filesDir, "recipe_photos/${entry.photo}").isFile)
        field("Поиск рецептов",entry.title)
        compose.onNodeWithTag("recipe-list").performScrollToNode(hasTestTag("recipe-card-${entry.id}"))
        compose.onNode(hasTestTag("recipe-card-${entry.id}") and hasClickAction()).performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("Об иллюстрации").fetchSemanticsNodes().isNotEmpty() }
        click("Об иллюстрации")
        compose.onNodeWithText("О фотографии").assertExists()
        click("Закрыть")
    }

    @Test fun savedRecipeShowsMainPhotoInListAndEditor() {
        val context = compose.activity
        val id = java.util.UUID.randomUUID().toString()
        val photoName = java.util.UUID.randomUUID().toString()
        val directory = java.io.File(context.filesDir, "recipe_photos").apply { mkdirs() }
        val file = java.io.File(directory, photoName)
        val bitmap = android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.rgb(120, 160, 85))
            file.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        val title = "Рецепт с главным фото " + System.nanoTime()
        kotlinx.coroutines.runBlocking {
            PlannerDb.get(context).recipes().save(Recipe(id, null, title, "Огурец", "Нарезать", "4", "10 мин", photoName, ""))
        }
        click("Рецепты")
        // Search instead of scrolling through all 143 seeded Chester rows while
        // their asynchronous thumbnails are being composed on the wide display.
        field("Поиск рецептов", title)
        compose.onNodeWithTag("recipe-list").performScrollToNode(hasTestTag("recipe-card-" + id))
        val description = "Главное фото: " + title
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(description, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("recipe-card-" + id).assertExists()
        capture("recipe-list-thumbnail")
        // The search field also contains title; select the unique clickable card.
        compose.onNode(hasTestTag("recipe-card-" + id) and hasClickAction()).performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription("Фото рецепта").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Фото рецепта").assertIsDisplayed()
        compose.onNodeWithTag("recipe-detail").performScrollToNode(hasText("Изменить"))
        click("Изменить")
        // The editor decodes the image asynchronously, just as the gallery and detail do.
        compose.waitUntil(15000) {
            compose.onAllNodesWithContentDescription("Фото рецепта").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Фото рецепта").assertExists()
        click("Отмена")
        compose.onNodeWithTag("recipe-detail").performScrollToNode(hasText("Назад"))
        click("Назад")
        compose.onNodeWithTag("recipe-list").performScrollToNode(hasTestTag("recipe-card-" + id))
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(description, useUnmergedTree = true).assertIsDisplayed()
    }
    @Test fun liveRecipeImportFromLink() {
        click("Рецепты")
        compose.onNodeWithTag("recipe-add-menu").performClick()
        click("Импорт по ссылке")
        field("Ссылка на рецепт", "https://www.russianfood.com/recipes/recipe.php?rid=177829")
        click("Импортировать")
        compose.waitUntil(90000) {
            compose.onAllNodesWithContentDescription("Фото рецепта").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Не удалось импортировать:", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Фото рецепта").assertExists()
        compose.onNode(hasText("Сохранить") and hasClickAction()).assertIsEnabled()
        capture("recipe-import-preview")
        click("Сохранить")
        compose.waitUntil(10000) { kotlinx.coroutines.runBlocking { PlannerDb.get(compose.activity).recipes().recipes().first().any { it.title == "Рагу из курицы и картофеля" } } }
        compose.onNodeWithTag("recipe-detail").performScrollToNode(hasText("Назад"))
        click("Назад")
        field("Поиск рецептов","Рагу из курицы и картофеля")
        compose.onNodeWithTag("recipe-list").performScrollToNode(hasText("Рагу из курицы и картофеля"))
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("Главное фото: Рагу из курицы и картофеля", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Главное фото: Рагу из курицы и картофеля", useUnmergedTree = true).assertIsDisplayed()
        capture("recipe-imported-thumbnail")
    }
}
