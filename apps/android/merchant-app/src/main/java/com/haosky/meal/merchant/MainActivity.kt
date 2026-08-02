package com.haosky.meal.merchant

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Assignment
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.ImageNotSupported
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import com.haosky.meal.shared.ApiFactory
import com.haosky.meal.shared.DeviceRequest
import com.haosky.meal.shared.LoginRequest
import com.haosky.meal.shared.MealApi
import com.haosky.meal.shared.RecipeStep
import com.haosky.meal.shared.Session
import com.haosky.meal.shared.RefreshRequest
import com.haosky.meal.shared.SessionStore
import com.haosky.meal.shared.WorkAction
import com.haosky.meal.shared.WorkItem
import com.haosky.meal.shared.WorkOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BrandGreen = Color(0xFF176B45)
private val DeepGreen = Color(0xFF0E4F35)
private val Coral = Color(0xFFD85F48)
private val Gold = Color(0xFFB68128)
private val Canvas = Color(0xFFF5F7F6)
private val Ink = Color(0xFF17211C)
private val Muted = Color(0xFF66736C)
private val Line = Color(0xFFDDE4E0)

private val MerchantColors = lightColorScheme(
    primary = BrandGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7F0E2),
    onPrimaryContainer = DeepGreen,
    secondary = Gold,
    secondaryContainer = Color(0xFFFFEFCB),
    tertiary = Coral,
    tertiaryContainer = Color(0xFFFFDDD6),
    background = Canvas,
    surface = Color.White,
    surfaceVariant = Color(0xFFEAF0ED),
    onSurface = Ink,
    onSurfaceVariant = Muted,
    outlineVariant = Line,
    error = Color(0xFFB3261E)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = MerchantColors) {
                MerchantApp(applicationContext)
            }
        }
    }
}

@Composable
private fun MerchantApp(context: Context) {
    val api = remember { ApiFactory.create(BuildConfig.API_BASE_URL) }
    val cachedSession = remember { SessionStore.load(context) }
    var session by remember { mutableStateOf(cachedSession) }
    var restoring by remember { mutableStateOf(cachedSession != null) }
    LaunchedEffect(cachedSession) {
        cachedSession?.let { cached ->
            ApiFactory.accessToken = cached.accessToken
            runCatching { api.refresh(RefreshRequest(cached.refreshToken, "android-b")) }
                .onSuccess {
                    ApiFactory.accessToken = it.accessToken
                    SessionStore.save(context, it)
                    session = it
                }
                .onFailure {
                    ApiFactory.accessToken = null
                    SessionStore.clear(context)
                    session = null
                }
        }
        restoring = false
    }
    if (restoring) {
        Box(Modifier.fillMaxSize().background(Canvas), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else if (session == null) {
        MerchantLogin { account, password ->
            api.login(LoginRequest(account, password, "android-b")).also {
                ApiFactory.accessToken = it.accessToken
                SessionStore.save(context, it)
                api.registerDevice(DeviceRequest("ANDROID_B", "android-b", "UNIFIED_PUSH", "development-token"))
                session = it
            }
        }
    } else {
        Workbench(api, session!!) {
            ApiFactory.accessToken = null
            SessionStore.clear(context)
            session = null
        }
    }
}

@Composable
private fun MerchantLogin(login: suspend (String, String) -> Session) {
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().background(Canvas)) {
        Column(
            Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(color = BrandGreen, shape = RoundedCornerShape(18.dp), shadowElevation = 8.dp) {
                Icon(Icons.Rounded.Restaurant, null, Modifier.padding(18.dp).size(38.dp), tint = Color.White)
            }
            Spacer(Modifier.height(22.dp))
            Text("昊食商家", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Ink)
            Text("让每一道菜准时、标准地交付", color = Muted, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(30.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    OutlinedTextField(account, { account = it }, label = { Text("商家账号") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(password, { password = it }, label = { Text("密码") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = {
                            scope.launch {
                                loading = true
                                error = ""
                                runCatching { login(account, password) }.onFailure { error = it.message ?: "登录失败" }
                                loading = false
                            }
                        },
                        enabled = !loading && account.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                        contentPadding = PaddingValues(vertical = 14.dp)
                    ) { Text(if (loading) "登录中..." else "进入工作台", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun Workbench(api: MealApi, session: Session, logout: () -> Unit) {
    var works by remember { mutableStateOf<List<WorkOrder>>(emptyList()) }
    var selected by remember { mutableStateOf<WorkOrder?>(null) }
    var message by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("PENDING") }
    var refreshing by remember { mutableStateOf(false) }
    var currentTab by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        refreshing = true
        runCatching { api.workOrders() }
            .onSuccess { latest ->
                works = latest
                selected = selected?.let { old -> latest.find { it.id == old.id } ?: old }
            }
        refreshing = false
    }

    LaunchedEffect(Unit) {
        while (true) {
            refresh()
            delay(10_000)
        }
    }

    if (selected != null) {
        Scaffold(
            containerColor = Canvas,
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Text("工单详情", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = { selected = null; message = "" }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") } },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.White)
                )
            }
        ) { padding ->
            WorkDetail(
                work = selected!!,
                message = message,
                accept = {
                    scope.launch {
                        runCatching { api.accept(selected!!.id, WorkAction(selected!!.version)) }
                            .onSuccess { selected = it; message = "接单成功，可以开始制作了" }
                            .onFailure { message = it.message ?: "接单失败" }
                    }
                },
                complete = {
                    scope.launch {
                        runCatching { api.complete(selected!!.id, WorkAction(selected!!.version)) }
                            .onSuccess { selected = it; message = "工单已完成"; refresh() }
                            .onFailure { message = it.message ?: "操作失败" }
                    }
                },
                exception = {
                    scope.launch {
                        runCatching { api.reportException(selected!!.id, WorkAction(selected!!.version, "现场处理异常")) }
                            .onSuccess { selected = it; message = "异常已上报" }
                            .onFailure { message = it.message ?: "上报失败" }
                    }
                },
                modifier = Modifier.padding(padding)
            )
        }
        return
    }

    Scaffold(
        containerColor = Canvas,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (currentTab == 0) "商家工作台" else "我的", fontWeight = FontWeight.Bold)
                        if (currentTab == 0) Text("每 10 秒自动同步", style = MaterialTheme.typography.labelSmall, color = Muted)
                    }
                },
                actions = {
                    if (currentTab == 0) IconButton(onClick = { scope.launch { refresh() } }, enabled = !refreshing) {
                        if (refreshing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Refresh, "刷新")
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.White)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Rounded.Home, null) }, label = { Text("首页") })
                NavigationBarItem(selected = currentTab == 1, onClick = { currentTab = 1 }, icon = { Icon(Icons.Rounded.Person, null) }, label = { Text("我的") })
            }
        }
    ) { padding ->
        if (currentTab == 0) {
            HomeScreen(works, filter, onFilter = { filter = it }, onSelect = { selected = it; message = "" }, modifier = Modifier.padding(padding))
        } else {
            ProfileScreen(session, works, logout, Modifier.padding(padding))
        }
    }
}

@Composable
private fun HomeScreen(
    works: List<WorkOrder>,
    filter: String,
    onFilter: (String) -> Unit,
    onSelect: (WorkOrder) -> Unit,
    modifier: Modifier = Modifier
) {
    val filters = listOf("PENDING" to "待接单", "PROCESSING" to "处理中", "COMPLETED" to "已完成", "EXCEPTION" to "异常")
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("今日履约", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("及时处理分配给你的制作任务", color = Muted, modifier = Modifier.padding(top = 3.dp, bottom = 14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("待接单", works.count { it.status == "PENDING" }, Coral, Icons.Rounded.Schedule, Modifier.weight(1f))
                MetricCard("处理中", works.count { it.status == "PROCESSING" }, BrandGreen, Icons.Rounded.Inventory2, Modifier.weight(1f))
                MetricCard("已完成", works.count { it.status == "COMPLETED" }, Gold, Icons.Rounded.CheckCircle, Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { option ->
                    FilterChip(selected = filter == option.first, onClick = { onFilter(option.first) }, label = { Text(option.second) })
                }
            }
        }
        val visible = works.filter { it.status == filter }
        items(visible, key = { it.id }) { work -> WorkOrderCard(work) { onSelect(work) } }
        if (visible.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 54.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Assignment, null, Modifier.size(46.dp), tint = Line)
                    Text("当前没有${workStatus(filter)}工单", color = Muted, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun MetricCard(title: String, count: Int, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Icon(icon, null, Modifier.size(20.dp), tint = color)
            Text(count.toString(), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.padding(top = 8.dp))
            Text(title, color = Muted, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun WorkOrderCard(work: WorkOrder, onClick: () -> Unit) {
    Card(onClick = onClick, colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(work.orderNo, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (work.storeName.isNotBlank()) Text(work.storeName, color = BrandGreen, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 3.dp))
                }
                StatusBadge(work.status)
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Line)
            work.items.forEach { item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(item.snapshot.dishName, Modifier.weight(1f), color = Ink)
                    Text("× ${item.quantity}", color = Muted)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Storefront, null, Modifier.size(16.dp), tint = Muted)
                Text(listOf(work.groupName, work.assigneeName ?: "等待接单").filter { it.isNotBlank() }.joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun ProfileScreen(session: Session, works: List<WorkOrder>, logout: () -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = DeepGreen), shape = RoundedCornerShape(8.dp)) {
                Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(Modifier.size(62.dp), shape = CircleShape, color = Color.White.copy(alpha = 0.16f)) {
                        Box(contentAlignment = Alignment.Center) { Text(session.user.name.take(1), fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                    }
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(session.user.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(userTypeName(session.user.userType), color = Color.White.copy(alpha = 0.75f), modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
        item {
            Text("工作信息", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(8.dp)) {
                ProfileRow(Icons.Rounded.Storefront, "所属门店", if (session.user.storeIds.isEmpty()) "全部门店" else "${session.user.storeIds.size} 家门店")
                HorizontalDivider(color = Line)
                ProfileRow(Icons.Rounded.Assignment, "可见工单", "${works.size} 单")
                HorizontalDivider(color = Line)
                ProfileRow(Icons.Rounded.CheckCircle, "已完成", "${works.count { it.status == "COMPLETED" }} 单")
                HorizontalDivider(color = Line)
                ProfileRow(Icons.Rounded.Person, "权限项", "${session.user.permissions.size} 项")
            }
        }
        item {
            OutlinedButton(onClick = logout, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 13.dp)) {
                Icon(Icons.Rounded.Logout, null, Modifier.size(19.dp))
                Text("退出登录", modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun ProfileRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = BrandGreen)
        Text(label, Modifier.weight(1f).padding(start = 12.dp), color = Ink)
        Text(value, color = Muted)
    }
}

@Composable
private fun WorkDetail(
    work: WorkOrder,
    message: String,
    accept: () -> Unit,
    complete: () -> Unit,
    exception: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = DeepGreen), shape = RoundedCornerShape(8.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(work.orderNo, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        StatusBadge(work.status)
                    }
                    Text(listOf(work.storeName, work.groupName).filter { it.isNotBlank() }.joinToString(" · "), color = Color.White.copy(alpha = 0.75f), modifier = Modifier.padding(top = 7.dp))
                    Text(work.assigneeName?.let { "处理人：$it" } ?: "尚未接单", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (message.isNotBlank()) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    Text(message, color = DeepGreen, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        items(work.items) { item -> RecipeCard(item) }
        item {
            when (work.status) {
                "PENDING" -> Button(onClick = accept, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 14.dp)) { Text("接单并开始制作", fontWeight = FontWeight.Bold) }
                "PROCESSING" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = exception, modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 13.dp)) { Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(18.dp)); Text("上报异常", modifier = Modifier.padding(start = 6.dp)) }
                    Button(onClick = complete, modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 13.dp)) { Text("出餐完成", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun RecipeCard(item: WorkItem) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(8.dp), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(8.dp)) {
                    Icon(Icons.Rounded.Restaurant, null, Modifier.padding(10.dp).size(24.dp), tint = BrandGreen)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(item.snapshot.dishName, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(item.snapshot.skuName, color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                Text("× ${item.quantity}", color = Coral, fontWeight = FontWeight.Bold)
            }
            HorizontalDivider(color = Line)
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                val recipe = item.recipeSnapshot
                RecipeSectionTitle("菜谱描述", Coral)
                Text(recipe.description.ifBlank { "暂无菜谱描述" }, color = if (recipe.description.isBlank()) Muted else Ink, lineHeight = 23.sp)

                RecipeSectionTitle("用料", Gold, Modifier.padding(top = 22.dp))
                if (recipe.ingredients.isEmpty()) Text("暂无用料信息", color = Muted)
                else recipe.ingredients.forEachIndexed { index, ingredient ->
                    Row(Modifier.fillMaxWidth().background(if (index % 2 == 0) Color(0xFFF4F7F5) else Color.White).padding(horizontal = 12.dp, vertical = 11.dp)) {
                        Text(ingredient.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Text(ingredient.amount.ifBlank { "适量" }, Modifier.weight(1f), color = Muted)
                    }
                }

                RecipeSectionTitle("小贴士", Gold, Modifier.padding(top = 22.dp))
                Surface(color = Color(0xFFFFF6DF), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(recipe.tips.ifBlank { "暂无小贴士" }, Modifier.padding(13.dp), color = if (recipe.tips.isBlank()) Muted else Ink, lineHeight = 22.sp)
                }

                RecipeSectionTitle("制作步骤", BrandGreen, Modifier.padding(top = 22.dp))
                if (recipe.steps.isEmpty()) Text("暂无制作步骤", color = Muted)
                else recipe.steps.sortedBy { it.stepNo }.forEach { step -> RecipeStepBlock(step) }
            }
        }
    }
}

@Composable
private fun RecipeSectionTitle(title: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(title, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun RecipeStepBlock(step: RecipeStep) {
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Surface(color = BrandGreen, shape = CircleShape, modifier = Modifier.size(30.dp)) {
                Box(contentAlignment = Alignment.Center) { Text(step.stepNo.toString(), color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium) }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(step.title.ifBlank { "第 ${step.stepNo} 步" }, fontWeight = FontWeight.Bold, color = Ink)
                Text(step.instruction, color = Muted, lineHeight = 22.sp, modifier = Modifier.padding(top = 5.dp))
                if (step.durationSeconds > 0) {
                    Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Schedule, null, Modifier.size(15.dp), tint = Gold)
                        Text("参考 ${formatDuration(step.durationSeconds)}", color = Gold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
        if (step.mediaUrl.isNotBlank()) {
            Spacer(Modifier.height(11.dp))
            StepMedia(step.mediaUrl)
        }
    }
}

@Composable
private fun StepMedia(path: String) {
    val isVideo = path.substringBefore('?').endsWith(".mp4", true)
    if (isVideo) {
        Surface(color = Color(0xFFE9EFEC), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.PlayCircle, null, Modifier.size(42.dp), tint = BrandGreen)
                Text("步骤视频", color = Muted, modifier = Modifier.padding(top = 6.dp))
            }
        }
    } else {
        SubcomposeAsyncImage(
            model = assetUrl(path),
            contentDescription = "步骤配图",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(8.dp)),
            loading = { Box(Modifier.fillMaxSize().background(Color(0xFFE9EFEC)), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp) } },
            error = {
                Column(Modifier.fillMaxSize().background(Color(0xFFE9EFEC)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.ImageNotSupported, null, tint = Muted)
                    Text("图片暂时无法加载", color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            },
            success = { SubcomposeAsyncImageContent() }
        )
    }
}

@Composable
private fun StatusBadge(status: String) {
    val (background, foreground) = when (status) {
        "PENDING" -> Color(0xFFFFE2DC) to Color(0xFF9D3828)
        "PROCESSING" -> Color(0xFFD7F0E2) to DeepGreen
        "COMPLETED" -> Color(0xFFFFEFCB) to Color(0xFF76520F)
        "EXCEPTION" -> Color(0xFFFFDAD6) to Color(0xFF8C1D18)
        else -> Color(0xFFE9EFEC) to Muted
    }
    Surface(color = background, shape = RoundedCornerShape(6.dp)) {
        Text(workStatus(status), color = foreground, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
    }
}

private fun assetUrl(path: String): String =
    if (path.startsWith("http://", true) || path.startsWith("https://", true)) path
    else BuildConfig.API_BASE_URL.trimEnd('/') + "/" + path.trimStart('/')

private fun formatDuration(seconds: Int): String = when {
    seconds < 60 -> "${seconds} 秒"
    seconds % 60 == 0 -> "${seconds / 60} 分钟"
    else -> "${seconds / 60} 分 ${seconds % 60} 秒"
}

private fun userTypeName(value: String) = when (value) {
    "EMPLOYEE" -> "门店员工"
    "MERCHANT" -> "商家管理员"
    "ADMIN" -> "系统管理员"
    else -> value
}

private fun workStatus(value: String) = when (value) {
    "PENDING" -> "待接单"
    "PROCESSING" -> "处理中"
    "COMPLETED" -> "已完成"
    "EXCEPTION" -> "异常"
    "CANCELED" -> "已取消"
    else -> value
}
