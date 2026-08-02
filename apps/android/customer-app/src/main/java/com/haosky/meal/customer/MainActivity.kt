package com.haosky.meal.customer

import android.graphics.BitmapFactory
import android.content.Context
import android.os.Bundle
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.haosky.meal.shared.ApiFactory
import com.haosky.meal.shared.CancelRequest
import com.haosky.meal.shared.CartItem
import com.haosky.meal.shared.CreateOrder
import com.haosky.meal.shared.DeviceRequest
import com.haosky.meal.shared.LoginRequest
import com.haosky.meal.shared.MealApi
import com.haosky.meal.shared.MenuSku
import com.haosky.meal.shared.OrderSummary
import com.haosky.meal.shared.RegisterRequest
import com.haosky.meal.shared.Session
import com.haosky.meal.shared.RefreshRequest
import com.haosky.meal.shared.SessionStore
import com.haosky.meal.shared.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val BrandGreen = Color(0xFF165B45)
private val BrandGreenSoft = Color(0xFFE4F0EA)
private val BrandCoral = Color(0xFFE6684A)
private val BrandGold = Color(0xFFF2B84B)
private val AppBackground = Color(0xFFF7F7F3)
private val Ink = Color(0xFF1C2521)
private val Muted = Color(0xFF6E7772)
private val Divider = Color(0xFFE3E6E2)
private val imageCache = LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(24)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = BrandGreen,
                    secondary = BrandCoral,
                    tertiary = BrandGold,
                    background = AppBackground,
                    surface = Color.White,
                    surfaceVariant = Color(0xFFF0F2EE),
                    onPrimary = Color.White,
                    onBackground = Ink,
                    onSurface = Ink
                )
            ) {
                CustomerApp(applicationContext)
            }
        }
    }
}

@Composable
private fun CustomerApp(context: Context) {
    val api = remember { ApiFactory.create(BuildConfig.API_BASE_URL) }
    val cachedSession = remember { SessionStore.load(context) }
    var session by remember { mutableStateOf(cachedSession) }
    var restoring by remember { mutableStateOf(cachedSession != null) }
    var registering by remember { mutableStateOf(false) }
    LaunchedEffect(cachedSession) {
        cachedSession?.let { cached ->
            ApiFactory.accessToken = cached.accessToken
            runCatching { api.refresh(RefreshRequest(cached.refreshToken, "android-c")) }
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
        Box(Modifier.fillMaxSize().background(AppBackground), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else if (session == null) {
        if (registering) {
            RegisterScreen(
                onBack = { registering = false },
                register = { name, account, password ->
                    api.register(RegisterRequest(account, name, password, "android-c")).also {
                        ApiFactory.accessToken = it.accessToken
                        SessionStore.save(context, it)
                        api.registerDevice(DeviceRequest("ANDROID_C", "android-c", "UNIFIED_PUSH", "development-token"))
                        session = it
                    }
                }
            )
        } else {
            LoginScreen(openRegister = { registering = true }) { account, password ->
                api.login(LoginRequest(account, password, "android-c")).also {
                    ApiFactory.accessToken = it.accessToken
                    SessionStore.save(context, it)
                    api.registerDevice(DeviceRequest("ANDROID_C", "android-c", "UNIFIED_PUSH", "development-token"))
                    session = it
                }
            }
        }
    } else {
        CustomerHome(api, session!!) {
            ApiFactory.accessToken = null
            SessionStore.clear(context)
            registering = false
            session = null
        }
    }
}

@Composable
private fun LoginScreen(
    openRegister: () -> Unit,
    login: suspend (String, String) -> Session
) {
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(
        Modifier
            .fillMaxSize()
            .background(AppBackground)
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Surface(color = BrandGreen, shape = RoundedCornerShape(8.dp)) {
            Text(
                "食",
                Modifier.padding(horizontal = 17.dp, vertical = 12.dp),
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(22.dp))
        Text("欢迎回来", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("登录后开始今天的美味选择", color = Muted, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(30.dp))
        OutlinedTextField(
            value = account,
            onValueChange = { account = it },
            label = { Text("账号") },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        )
        if (error.isNotBlank()) {
            Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp))
        }
        Button(
            onClick = {
                scope.launch {
                    loading = true
                    error = ""
                    runCatching { login(account, password) }
                        .onFailure { error = friendlyError(it) }
                    loading = false
                }
            },
            enabled = !loading,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp)
                .height(52.dp)
        ) {
            Text(if (loading) "登录中" else "登录", fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = openRegister, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("还没有账号？注册账号")
        }
    }
}

@Composable
private fun RegisterScreen(
    onBack: () -> Unit,
    register: suspend (String, String, String) -> Session
) {
    var name by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(
        Modifier
            .fillMaxSize()
            .background(AppBackground)
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回登录")
        }
        Spacer(Modifier.height(8.dp))
        Text("创建账号", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("注册后即可浏览门店并开始点餐", color = Muted, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { if (it.length <= 30) name = it },
            label = { Text("昵称") },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = account,
            onValueChange = { if (it.length <= 30) account = it },
            label = { Text("登录账号") },
            supportingText = { Text("4至30位字母、数字或下划线") },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { if (it.length <= 64) password = it },
            label = { Text("密码") },
            supportingText = { Text("至少8位，同时包含字母和数字") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = confirmation,
            onValueChange = { if (it.length <= 64) confirmation = it },
            label = { Text("确认密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        )
        if (error.isNotBlank()) {
            Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp))
        }
        Button(
            onClick = {
                val validation = validateRegistration(name, account, password, confirmation)
                if (validation != null) {
                    error = validation
                } else {
                    scope.launch {
                        loading = true
                        error = ""
                        runCatching { register(name.trim(), account.trim(), password) }
                            .onFailure { error = friendlyError(it) }
                        loading = false
                    }
                }
            },
            enabled = !loading,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp)
                .height(52.dp)
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (loading) "注册中" else "注册并登录", fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("已有账号，返回登录")
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CustomerHome(api: MealApi, session: Session, logout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var stores by remember { mutableStateOf<List<Store>>(emptyList()) }
    var menu by remember { mutableStateOf<List<MenuSku>>(emptyList()) }
    var orders by remember { mutableStateOf<List<OrderSummary>>(emptyList()) }
    val cart = remember { mutableStateMapOf<String, Int>() }
    var tab by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf("") }
    var dineIn by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var selectedStoreId by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var showCart by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var idempotencyKey by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var selectedOrder by remember { mutableStateOf<OrderSummary?>(null) }
    var orderDetailLoading by remember { mutableStateOf(false) }
    var canceling by remember { mutableStateOf(false) }

    suspend fun refresh() {
        refreshing = true
        loadError = ""
        runCatching {
            val latestStores = api.stores()
            val latestMenu = if (selectedStoreId.isNotBlank()) api.menu(selectedStoreId) else emptyList()
            val latestOrders = api.orders()
            Triple(latestStores, latestMenu, latestOrders)
        }.onSuccess { (latestStores, latestMenu, latestOrders) ->
            stores = latestStores
            if (selectedStoreId.isNotBlank() && stores.none { it.id == selectedStoreId }) {
                selectedStoreId = ""
                menu = emptyList()
                cart.clear()
            } else {
                menu = latestMenu
                val availableIds = menu.filter(::dishAvailable).mapTo(mutableSetOf()) { it.skuId }
                cart.keys.filterNot { it in availableIds }.forEach(cart::remove)
            }
            orders = latestOrders
        }.onFailure {
            loadError = friendlyError(it)
        }
        refreshing = false
        loading = false
    }

    suspend fun enterStore(store: Store) {
        selectedStoreId = store.id
        cart.clear()
        note = ""
        message = ""
        loadError = ""
        loading = true
        runCatching { api.menu(store.id) }
            .onSuccess { menu = it }
            .onFailure { loadError = friendlyError(it) }
        loading = false
    }

    fun changeQuantity(skuId: String, delta: Int) {
        val dish = menu.find { it.skuId == skuId } ?: return
        if (!dishAvailable(dish) && delta > 0) return
        cart[skuId] = ((cart[skuId] ?: 0) + delta).coerceIn(0, 99)
        if (cart[skuId] == 0) cart.remove(skuId)
        idempotencyKey = UUID.randomUUID().toString()
        message = ""
    }

    fun submitOrder() {
        if (submitting || cart.isEmpty()) return
        scope.launch {
            submitting = true
            val selected = cart.filterValues { it > 0 }.map { CartItem(it.key, it.value) }
            runCatching {
                api.createOrder(
                    idempotencyKey,
                    CreateOrder(selectedStoreId, if (dineIn) "DINE_IN" else "PICKUP", note, selected)
                )
            }.onSuccess {
                message = "订单 ${it.orderNo} 已提交"
                cart.clear()
                note = ""
                showCart = false
                idempotencyKey = UUID.randomUUID().toString()
                orders = api.orders()
                selectedOrder = it
                tab = 1
            }.onFailure { message = friendlyError(it) }
            submitting = false
        }
    }

    LaunchedEffect(Unit) { refresh() }
    val selectedStore = stores.find { it.id == selectedStoreId }
    val cartCount = cart.values.sum()
    val cartTotal = menu.sumOf { it.price * (cart[it.skuId] ?: 0) }
    LaunchedEffect(cartCount) { if (cartCount == 0) showCart = false }
    LaunchedEffect(tab) {
        if (tab == 1) {
            while (true) {
                delay(10_000)
                runCatching { api.orders() }.onSuccess { latest ->
                    orders = latest
                    selectedOrder?.let { current ->
                        latest.find { it.id == current.id }?.let { selectedOrder = it }
                    }
                }
            }
        }
    }
    val title = when {
        tab == 0 && selectedStore != null -> selectedStore.name
        tab == 1 -> "我的订单"
        tab == 2 -> "个人中心"
        else -> "昊食点餐"
    }

    Scaffold(
        containerColor = AppBackground,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (tab == 0 && selectedStore != null) {
                        IconButton(onClick = {
                            selectedStoreId = ""
                            menu = emptyList()
                            cart.clear()
                            showCart = false
                        }) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回店铺")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AppBackground)
            )
        },
        bottomBar = {
            Column {
                if (tab == 0 && selectedStore != null && cartCount > 0) {
                    FloatingCartBar(cartCount, cartTotal) { showCart = true }
                }
                AppNavigationBar(
                    selectedTab = tab,
                    onSelect = { next ->
                        tab = next
                        showCart = false
                        when (next) {
                            0 -> {
                                selectedStoreId = ""
                                menu = emptyList()
                                cart.clear()
                            }
                            1 -> scope.launch { orders = api.orders() }
                        }
                    }
                )
            }
        }
    ) { padding ->
        when {
            tab == 0 && selectedStore == null -> StoreList(
                padding = padding,
                userName = session.user.name,
                stores = stores,
                refreshing = refreshing,
                loading = loading,
                error = loadError,
                onRetry = { scope.launch { loading = true; refresh() } },
                onStoreClick = { scope.launch { enterStore(it) } }
            )

            tab == 0 -> MenuScreen(
                padding = padding,
                store = selectedStore,
                menu = menu,
                cart = cart,
                message = message,
                loading = loading,
                error = loadError,
                onRetry = { scope.launch { selectedStore?.let { enterStore(it) } } },
                onDecrease = { skuId -> changeQuantity(skuId, -1) },
                onIncrease = { skuId -> changeQuantity(skuId, 1) }
            )

            tab == 1 -> OrderList(
                padding = padding,
                orders = orders,
                refreshing = refreshing,
                error = loadError,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        loadError = ""
                        runCatching { api.orders() }
                            .onSuccess { orders = it }
                            .onFailure { loadError = friendlyError(it) }
                        refreshing = false
                    }
                },
                onOrderClick = { order ->
                    selectedOrder = order
                    orderDetailLoading = true
                    scope.launch {
                        runCatching { api.order(order.id) }
                            .onSuccess { selectedOrder = it }
                            .onFailure { loadError = friendlyError(it) }
                        orderDetailLoading = false
                    }
                },
                onCancel = { orderId ->
                    scope.launch {
                        api.cancelOrder(orderId, CancelRequest("顾客取消"))
                        orders = api.orders()
                    }
                }
            )

            else -> ProfileScreen(padding, session, orders.size, logout)
        }
    }

    if (showCart) {
        CartDetailSheet(
            menu = menu,
            cart = cart,
            total = cartTotal,
            note = note,
            dineIn = dineIn,
            onDismiss = { showCart = false },
            onClear = { cart.clear(); idempotencyKey = UUID.randomUUID().toString() },
            onNoteChange = { note = it },
            onDineInChange = { dineIn = it },
            onDecrease = { skuId -> changeQuantity(skuId, -1) },
            onIncrease = { skuId -> changeQuantity(skuId, 1) },
            submitting = submitting,
            onSubmit = ::submitOrder
        )
    }
    selectedOrder?.let { order ->
        OrderDetailSheet(
            order = order,
            storeName = stores.find { it.id == order.storeId }?.name ?: "门店订单",
            loading = orderDetailLoading,
            canceling = canceling,
            onDismiss = { selectedOrder = null },
            onRefresh = {
                orderDetailLoading = true
                scope.launch {
                    runCatching { api.order(order.id) }.onSuccess { selectedOrder = it }
                    orderDetailLoading = false
                }
            },
            onCancel = {
                canceling = true
                scope.launch {
                    runCatching { api.cancelOrder(order.id, CancelRequest("顾客取消")) }
                        .onSuccess { canceled ->
                            selectedOrder = canceled
                            orders = orders.map { if (it.id == canceled.id) canceled else it }
                        }
                        .onFailure { loadError = friendlyError(it) }
                    canceling = false
                }
            }
        )
    }
}

@Composable
private fun AppNavigationBar(selectedTab: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Triple("首页", R.drawable.ic_home, 0),
        Triple("订单", R.drawable.ic_receipt, 1),
        Triple("我的", R.drawable.ic_person, 2)
    )
    NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
        items.forEach { (label, icon, index) ->
            NavigationBarItem(
                selected = selectedTab == index,
                onClick = { onSelect(index) },
                icon = { Icon(painterResource(icon), contentDescription = label) },
                label = { Text(label, fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = BrandGreen,
                    selectedTextColor = BrandGreen,
                    indicatorColor = BrandGreenSoft,
                    unselectedIconColor = Muted,
                    unselectedTextColor = Muted
                )
            )
        }
    }
}

@Composable
private fun StoreList(
    padding: PaddingValues,
    userName: String,
    stores: List<Store>,
    refreshing: Boolean,
    loading: Boolean,
    error: String,
    onRetry: () -> Unit,
    onStoreClick: (Store) -> Unit
) {
    LazyColumn(
        Modifier
            .padding(padding)
            .fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(color = BrandGreen, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) {
                    Text("你好，$userName", color = Color.White.copy(alpha = 0.78f))
                    Text(
                        "今天想吃点什么？",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    Row(
                        Modifier.padding(top = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FeatureLabel("门店现做")
                        FeatureLabel("进度可查")
                        FeatureLabel("到店即取")
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
                Text("附近门店", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("选择营业中的门店开始点餐", color = Muted, modifier = Modifier.padding(top = 3.dp))
            }
        }
        if (loading) item { LoadingState("正在获取营业门店") }
        if (error.isNotBlank()) item { ErrorState(error, onRetry) }
        items(stores, key = { it.id }) { store ->
            StoreCard(store, stores.indexOf(store), onStoreClick)
        }
        if (stores.isEmpty() && !refreshing && !loading && error.isBlank()) {
            item { EmptyState("当前没有营业中的店铺") }
        }
    }
}

@Composable
private fun FeatureLabel(text: String) {
    Surface(color = Color.White.copy(alpha = 0.13f), shape = RoundedCornerShape(6.dp)) {
        Text(
            text,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun StoreCard(store: Store, index: Int, onClick: (Store) -> Unit) {
    Card(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .clickable { onClick(store) },
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Divider),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                color = if (index % 2 == 0) Color(0xFFFFE6DE) else Color(0xFFFFF0C9),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(66.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        store.name.take(1),
                        color = if (index % 2 == 0) BrandCoral else Color(0xFFA76A00),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(store.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                if (store.pickupNote.isNotBlank()) {
                    Text(
                        store.pickupNote,
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 5.dp)
                    )
                }
                if (store.contact.isNotBlank()) {
                    Text(store.contact, color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 3.dp))
                }
                store.businessHours?.takeIf { it.start.isNotBlank() && it.end.isNotBlank() }?.let {
                    Text("营业时间 ${it.start} - ${it.end}", color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 3.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF2E9B67)))
                    Spacer(Modifier.width(5.dp))
                    Text("营业中", color = Color(0xFF247A52), style = MaterialTheme.typography.labelMedium)
                }
                Text("进店", color = BrandGreen, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
            }
        }
    }
}

@Composable
private fun MenuScreen(
    padding: PaddingValues,
    store: Store?,
    menu: List<MenuSku>,
    cart: Map<String, Int>,
    message: String,
    loading: Boolean,
    error: String,
    onRetry: () -> Unit,
    onDecrease: (String) -> Unit,
    onIncrease: (String) -> Unit
) {
    var selectedCategory by remember(menu) { mutableStateOf("全部") }
    val categories = remember(menu) { listOf("全部") + menu.map { it.categoryName }.distinct() }
    val filteredMenu = if (selectedCategory == "全部") menu else menu.filter { it.categoryName == selectedCategory }
    LazyColumn(
        Modifier
            .padding(padding)
            .fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(color = BrandGreenSoft, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_store), contentDescription = null, tint = BrandGreen)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("今日菜单", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(store?.pickupNote?.ifBlank { "门店现做，新鲜出餐" } ?: "门店现做，新鲜出餐", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (message.isNotBlank()) {
            item {
                Surface(color = Color(0xFFFFF0C9), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(message, color = Color(0xFF7A5200), fontWeight = FontWeight.Medium, modifier = Modifier.padding(12.dp))
                }
            }
        }
        if (loading) item { LoadingState("正在准备菜单") }
        if (error.isNotBlank()) item { ErrorState(error, onRetry) }
        if (!loading && error.isBlank() && categories.size > 1) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories, key = { it }) { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = { selectedCategory = category },
                            label = { Text(category) }
                        )
                    }
                }
            }
        }
        items(filteredMenu, key = { it.skuId }) { dish ->
            DishCard(dish, cart[dish.skuId] ?: 0, onDecrease, onIncrease)
        }
        if (filteredMenu.isEmpty() && !loading && error.isBlank()) item { EmptyState(if (menu.isEmpty()) "菜单正在准备中" else "这个分类暂时没有菜品") }
    }
}

@Composable
private fun DishCard(
    dish: MenuSku,
    quantity: Int,
    onDecrease: (String) -> Unit,
    onIncrease: (String) -> Unit
) {
    val available = dishAvailable(dish)
    Card(
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Divider),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = dishColor(dish.categoryName),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.size(72.dp)
                ) {
                    DishThumbnail(dish.imageUrl, dish.categoryName)
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(dish.categoryName, style = MaterialTheme.typography.labelSmall, color = BrandGreen)
                    Text(dish.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(
                        dish.description.ifBlank { dish.skuName },
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                    if (!available) {
                        Text(
                            unavailableLabel(dish),
                            color = BrandCoral,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "¥%.2f".format(dish.price / 100.0),
                    color = BrandCoral,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                QuantityStepper(quantity, { onDecrease(dish.skuId) }, { onIncrease(dish.skuId) }, available)
            }
        }
    }
}

@Composable
private fun QuantityStepper(quantity: Int, onDecrease: () -> Unit, onIncrease: () -> Unit, canIncrease: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = onDecrease,
            enabled = quantity > 0,
            contentPadding = PaddingValues(0.dp),
            shape = CircleShape,
            modifier = Modifier.size(34.dp)
        ) { Text("−", style = MaterialTheme.typography.titleMedium) }
        Text(
            quantity.toString(),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 13.dp)
        )
        Button(
            onClick = onIncrease,
            enabled = canIncrease && quantity < 99,
            contentPadding = PaddingValues(0.dp),
            shape = CircleShape,
            modifier = Modifier.size(34.dp)
        ) { Text("+", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun FloatingCartBar(count: Int, total: Int, onClick: () -> Unit) {
    Surface(
        color = Ink,
        shape = RoundedCornerShape(8.dp),
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = BrandCoral, shape = CircleShape, modifier = Modifier.size(42.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_cart), contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text("购物车 · $count 件", color = Color.White, fontWeight = FontWeight.Bold)
                Text("点击查看已选菜品", color = Color.White.copy(alpha = 0.62f), style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("¥%.2f".format(total / 100.0), color = BrandGold, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text("查看详情", color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CartDetailSheet(
    menu: List<MenuSku>,
    cart: Map<String, Int>,
    total: Int,
    note: String,
    dineIn: Boolean,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onNoteChange: (String) -> Unit,
    onDineInChange: (Boolean) -> Unit,
    onDecrease: (String) -> Unit,
    onIncrease: (String) -> Unit,
    submitting: Boolean,
    onSubmit: () -> Unit
) {
    val selected = menu.filter { (cart[it.skuId] ?: 0) > 0 }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppBackground,
        dragHandle = null
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("购物车详情", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("共 ${cart.values.sum()} 件菜品", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onClear) { Text("清空", color = BrandCoral) }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Divider)
            LazyColumn(
                modifier = Modifier.heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(selected, key = { it.skuId }) { dish ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = dishColor(dish.categoryName), shape = RoundedCornerShape(8.dp), modifier = Modifier.size(48.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(dish.categoryName.take(1), color = Ink.copy(alpha = 0.72f), fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(dish.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("¥%.2f".format(dish.price / 100.0), color = BrandCoral, style = MaterialTheme.typography.bodySmall)
                        }
                        QuantityStepper(
                            cart[dish.skuId] ?: 0,
                            { onDecrease(dish.skuId) },
                            { onIncrease(dish.skuId) },
                            dishAvailable(dish)
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Divider)
            Text("取餐方式", fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = !dineIn,
                    onClick = { onDineInChange(false) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    label = { Text("到店自取") }
                )
                SegmentedButton(
                    selected = dineIn,
                    onClick = { onDineInChange(true) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    label = { Text("堂食") }
                )
            }
            OutlinedTextField(
                value = note,
                onValueChange = onNoteChange,
                label = { Text("口味或取餐备注") },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            )
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("合计", color = Muted, style = MaterialTheme.typography.bodySmall)
                    Text("¥%.2f".format(total / 100.0), color = BrandCoral, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onSubmit,
                    enabled = selected.isNotEmpty() && !submitting,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(50.dp),
                    contentPadding = PaddingValues(horizontal = 28.dp)
                ) {
                    if (submitting) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (submitting) "提交中" else "提交订单", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun OrderList(
    padding: PaddingValues,
    orders: List<OrderSummary>,
    refreshing: Boolean,
    error: String,
    onRefresh: () -> Unit,
    onOrderClick: (OrderSummary) -> Unit,
    onCancel: (String) -> Unit
) {
    var filter by remember { mutableStateOf("全部") }
    val filters = listOf("全部", "进行中", "已完成", "已取消")
    val visibleOrders = orders.filter {
        when (filter) {
            "进行中" -> it.status in setOf("PENDING_ACCEPTANCE", "PROCESSING", "EXCEPTION", "ROUTING_FAILED")
            "已完成" -> it.status == "COMPLETED"
            "已取消" -> it.status == "CANCELED"
            else -> true
        }
    }
    LazyColumn(
        Modifier
            .padding(padding)
            .fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("全部订单", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("制作进度会在这里实时更新", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(enabled = !refreshing, onClick = onRefresh) {
                    Text(if (refreshing) "刷新中" else "刷新")
                }
            }
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters, key = { it }) { item ->
                    FilterChip(selected = filter == item, onClick = { filter = item }, label = { Text(item) })
                }
            }
        }
        if (error.isNotBlank()) item { ErrorState(error, onRefresh) }
        items(visibleOrders, key = { it.id }) { order ->
            OrderCard(order, { onOrderClick(order) }, onCancel)
        }
        if (visibleOrders.isEmpty() && !refreshing && error.isBlank()) item { EmptyState(if (orders.isEmpty()) "还没有订单，去首页挑点喜欢的吧" else "当前筛选下没有订单") }
    }
}

@Composable
private fun OrderCard(order: OrderSummary, onClick: () -> Unit, onCancel: (String) -> Unit) {
    val statusColor = orderStatusColor(order.status)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Divider),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(order.orderNo, fontWeight = FontWeight.Bold)
                    Text("${if (order.orderType == "DINE_IN") "堂食" else "到店自取"} · ${formatTime(order.createdAt)}", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                Surface(color = statusColor.copy(alpha = 0.12f), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        orderStatus(order.status),
                        color = statusColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            HorizontalDivider(color = Divider)
            order.items.take(3).forEach {
                Row {
                    Text("${it.snapshot.dishName} · ${it.snapshot.skuName}", Modifier.weight(1f))
                    Text("× ${it.quantity}", color = Muted)
                }
            }
            if (order.items.size > 3) Text("还有 ${order.items.size - 3} 项菜品", color = Muted, style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("合计", color = Muted, modifier = Modifier.weight(1f))
                Text("¥%.2f".format(order.totalAmount / 100.0), color = BrandCoral, fontWeight = FontWeight.Bold)
            }
            order.note?.takeIf { it.isNotBlank() }?.let { Text("备注：$it", color = Muted, style = MaterialTheme.typography.bodySmall) }
            order.timeline.lastOrNull()?.let {
                Surface(color = AppBackground, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(it.reason, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
                }
            }
            if (order.status == "PENDING_ACCEPTANCE") {
                TextButton(onClick = { onCancel(order.id) }, modifier = Modifier.align(Alignment.End)) {
                    Text("取消订单", color = BrandCoral)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun OrderDetailSheet(
    order: OrderSummary,
    storeName: String,
    loading: Boolean,
    canceling: Boolean,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onCancel: () -> Unit
) {
    var confirmCancel by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppBackground
    ) {
        LazyColumn(
            modifier = Modifier.heightIn(max = 680.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("订单详情", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(order.orderNo, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onRefresh, enabled = !loading) { Text(if (loading) "刷新中" else "刷新") }
                }
            }
            item {
                Surface(color = orderStatusColor(order.status).copy(alpha = 0.1f), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(orderStatus(order.status), color = orderStatusColor(order.status), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text(orderStatusHint(order.status), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
                            }
                            if (loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                        StatusProgress(order.status)
                    }
                }
            }
            item { SectionTitle("菜品明细") }
            items(order.items) { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = dishColor(item.snapshot.dishName), shape = RoundedCornerShape(8.dp), modifier = Modifier.size(44.dp)) {
                        Box(contentAlignment = Alignment.Center) { Text(item.snapshot.dishName.take(1), fontWeight = FontWeight.Bold) }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.snapshot.dishName, fontWeight = FontWeight.Medium)
                        Text(item.snapshot.skuName, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("× ${item.quantity}", color = Muted)
                    Spacer(Modifier.width(14.dp))
                    Text("¥%.2f".format(item.unitPrice * item.quantity / 100.0), fontWeight = FontWeight.Medium)
                }
            }
            item {
                HorizontalDivider(color = Divider)
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("订单合计", Modifier.weight(1f), color = Muted)
                    Text("¥%.2f".format(order.totalAmount / 100.0), color = BrandCoral, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
            item { SectionTitle("订单信息") }
            item {
                Card(
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Divider)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        DetailRow("门店", storeName)
                        DetailRow("取餐方式", if (order.orderType == "DINE_IN") "堂食" else "到店自取")
                        DetailRow("下单时间", formatDateTime(order.createdAt))
                        order.note?.takeIf { it.isNotBlank() }?.let { DetailRow("订单备注", it) }
                    }
                }
            }
            item { SectionTitle("状态记录") }
            items(order.timeline) { timeline ->
                Row {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(24.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(orderStatusColor(timeline.toStatus)))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(timeline.reason.ifBlank { orderStatus(timeline.toStatus) }, fontWeight = FontWeight.Medium)
                        Text("${orderStatus(timeline.toStatus)} · ${formatDateTime(timeline.createdAt)}", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (order.status == "PENDING_ACCEPTANCE") {
                item {
                    OutlinedButton(
                        onClick = { confirmCancel = true },
                        enabled = !canceling,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, BrandCoral),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(if (canceling) "取消中" else "取消订单", color = BrandCoral)
                    }
                }
            }
        }
    }
    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("确认取消订单？") },
            text = { Text("取消后门店将不再制作，本操作无法撤销。") },
            confirmButton = {
                TextButton(onClick = { confirmCancel = false; onCancel() }) { Text("确认取消", color = BrandCoral) }
            },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("暂不取消") } }
        )
    }
}

@Composable
private fun StatusProgress(status: String) {
    val progress = when (status) {
        "PENDING_ACCEPTANCE" -> 1
        "PROCESSING", "EXCEPTION" -> 2
        "COMPLETED" -> 3
        else -> 0
    }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { index ->
            Box(
                Modifier
                    .weight(1f)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (index < progress) orderStatusColor(status) else Divider)
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text("已下单", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Muted)
        Text("制作中", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Muted)
        Text("已完成", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Muted)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row {
        Text(label, color = Muted, modifier = Modifier.width(76.dp))
        Text(value, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ProfileScreen(padding: PaddingValues, session: Session, orderCount: Int, logout: () -> Unit) {
    Column(
        Modifier
            .padding(padding)
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Surface(color = BrandGreen, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(color = Color.White.copy(alpha = 0.15f), shape = CircleShape, modifier = Modifier.size(58.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(session.user.name.take(1), color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(session.user.name, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("欢迎使用昊食点餐", color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Divider)
        ) {
            ListItem(headlineContent = { Text("账号类型") }, supportingContent = { Text(if (session.user.userType == "CUSTOMER") "顾客" else session.user.userType) })
            HorizontalDivider(color = Divider)
            ListItem(headlineContent = { Text("累计订单") }, supportingContent = { Text("$orderCount 笔") })
            HorizontalDivider(color = Divider)
            ListItem(headlineContent = { Text("服务状态") }, supportingContent = { Text("已连接") })
            HorizontalDivider(color = Divider)
            ListItem(headlineContent = { Text("应用版本") }, supportingContent = { Text(BuildConfig.VERSION_NAME) })
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(
            onClick = logout,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, BrandCoral),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp)
                .height(50.dp)
        ) {
            Text("退出登录", color = BrandCoral, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EmptyState(message: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
        Text(message, color = Muted)
    }
}

@Composable
private fun LoadingState(message: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 44.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(message, color = Muted)
    }
}

@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    Surface(
        color = Color(0xFFFFE9E3),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("暂时加载失败", color = BrandCoral, fontWeight = FontWeight.Bold)
            Text(message, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
            TextButton(onClick = onRetry, contentPadding = PaddingValues(0.dp)) { Text("重新加载") }
        }
    }
}

@Composable
private fun DishThumbnail(imageUrl: String, categoryName: String) {
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(imageCache.get(imageUrl), imageUrl) {
        if (imageUrl.isNotBlank() && value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val resolved = URI(BuildConfig.API_BASE_URL).resolve(imageUrl).toURL()
                    resolved.openStream().use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                }.getOrNull()?.also { imageCache.put(imageUrl, it) }
            }
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(categoryName.take(1), color = Ink.copy(alpha = 0.72f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

private fun dishAvailable(dish: MenuSku) =
    dish.status == "ON_SALE" && dish.saleStatus == "ON_SALE" && dish.inventoryStatus == "AVAILABLE"

private fun unavailableLabel(dish: MenuSku) = when {
    dish.inventoryStatus != "AVAILABLE" -> "今日售罄"
    dish.saleStatus != "ON_SALE" || dish.status != "ON_SALE" -> "暂停售卖"
    else -> "不可购买"
}

private fun friendlyError(error: Throwable): String {
    return ApiFactory.friendlyMessage(error)
}

private fun validateRegistration(name: String, account: String, password: String, confirmation: String): String? = when {
    name.trim().isBlank() -> "请输入昵称"
    name.trim().length > 30 -> "昵称不能超过30个字符"
    !Regex("^[A-Za-z0-9_]{4,30}$").matches(account.trim()) -> "账号只能使用4至30位字母、数字或下划线"
    password.length !in 8..64 -> "密码长度必须为8至64位"
    password.none(Char::isLetter) || password.none(Char::isDigit) -> "密码必须同时包含字母和数字"
    password != confirmation -> "两次输入的密码不一致"
    else -> null
}

private fun formatTime(value: String): String = formatDate(value, "MM-dd HH:mm")

private fun formatDateTime(value: String): String = formatDate(value, "yyyy-MM-dd HH:mm")

private fun formatDate(value: String, pattern: String): String = runCatching {
    OffsetDateTime.parse(value)
        .atZoneSameInstant(ZoneId.of("Asia/Shanghai"))
        .format(DateTimeFormatter.ofPattern(pattern))
}.getOrDefault(value.take(16).replace('T', ' '))

private fun dishColor(category: String): Color = when {
    category.contains("热") -> Color(0xFFFFDDD4)
    category.contains("凉") -> Color(0xFFDCEFE7)
    category.contains("饮") -> Color(0xFFDDEAF7)
    category.contains("主") -> Color(0xFFFFE9C5)
    else -> Color(0xFFE9E1F5)
}

private fun orderStatus(value: String) = when (value) {
    "PENDING_ACCEPTANCE" -> "待接单"
    "PROCESSING" -> "制作中"
    "COMPLETED" -> "已完成"
    "CANCELED" -> "已取消"
    "EXCEPTION" -> "处理异常"
    "ROUTING_FAILED" -> "分单异常"
    else -> value
}

private fun orderStatusHint(value: String) = when (value) {
    "PENDING_ACCEPTANCE" -> "订单已送达门店，正在等待接单"
    "PROCESSING" -> "门店正在制作，请留意最新进度"
    "COMPLETED" -> "菜品已经制作完成，可以取餐了"
    "CANCELED" -> "订单已取消，不会继续制作"
    "EXCEPTION" -> "制作过程出现异常，门店正在处理"
    "ROUTING_FAILED" -> "订单暂未成功分配，工作人员正在处理"
    else -> "订单状态已更新"
}

private fun orderStatusColor(value: String) = when (value) {
    "PENDING_ACCEPTANCE" -> Color(0xFFB27300)
    "PROCESSING" -> Color(0xFF247A52)
    "COMPLETED" -> Color(0xFF315D9B)
    "CANCELED" -> Muted
    "EXCEPTION" -> Color(0xFFB43B32)
    "ROUTING_FAILED" -> Color(0xFFB43B32)
    else -> Muted
}
