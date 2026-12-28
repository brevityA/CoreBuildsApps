package tv.corebuilds.iconpack

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Core Premium (Plus in code) over Google Play Billing (play build type only).
 *
 * One managed product, [PRODUCT_ID], bought once and never consumed. Owning it
 * stores the purchase token on this TV; the auditor sends that token with an
 * icon request, and the request broker asks Google whether it is a real,
 * unrefunded purchase before it labels the issue priority. The app itself
 * grants nothing on the token's word, so a copied token buys nothing either.
 *
 * Every app start ([sync]) and every Support visit re-read Play's own list
 * of purchases, so a refund or a reinstall settles the stored token without
 * anyone opening Support.
 */
object PlusStore {
    const val AVAILABLE = true

    /**
     * The one-time product in Play Console (Monetize > Products > In-app
     * products). Buyers never see the id, only the product's name, which is
     * Core Premium; the id keeps the code name because Play never lets an id
     * be renamed or reused.
     */
    const val PRODUCT_ID = "core_builds_plus"

    private const val TAG = "CoreBuilds/Plus"
    private const val RETRY_MS = 5_000L
    private const val PREFS = "plus"
    private const val KEY_TOKEN = "purchase_token"

    /** The token of an owned, confirmed Plus purchase, or null. */
    fun purchaseToken(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TOKEN, null)

    private fun storeToken(context: Context, token: String?) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (token == null) edit.remove(KEY_TOKEN) else edit.putString(KEY_TOKEN, token)
        edit.apply()
    }

    fun session(activity: Activity, onState: (PlusState) -> Unit): PlusSession =
        BillingSession(activity, onState).also { it.start() }

    /** When the last [sync] asked, on the monotonic clock; null before the first. */
    @Volatile private var lastSync: Long? = null

    /**
     * Each time Home comes back to the screen, at most once a minute
     * ([Plus.recheckDue]), quietly: ask Play what this account owns and make
     * the stored token agree. A promo code redeemed in the Play Store or on a
     * phone, a purchase made on another TV, one that cleared after being
     * pending, and a refund all land here, without restarting an app a TV may
     * keep running for weeks. Any failure leaves the token as it was;
     * Support's own refresh is the fallback.
     */
    fun sync(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (!Plus.recheckDue(lastSync, now)) return
        lastSync = now
        val app = context.applicationContext
        val client = BillingClient.newBuilder(app)
            .setListener { _, _ -> }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build()
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode != BillingResponseCode.OK) {
                    client.endConnection()
                    return
                }
                val params = QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build()
                client.queryPurchasesAsync(params) { answer, purchases ->
                    if (answer.responseCode != BillingResponseCode.OK) {
                        client.endConnection()
                        return@queryPurchasesAsync
                    }
                    val plus = purchases.firstOrNull {
                        PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED
                    }
                    storeToken(app, plus?.purchaseToken)
                    if (plus != null && !plus.isAcknowledged) {
                        val ack = AcknowledgePurchaseParams.newBuilder()
                            .setPurchaseToken(plus.purchaseToken).build()
                        client.acknowledgePurchase(ack) { client.endConnection() }
                    } else {
                        client.endConnection()
                    }
                }
            }

            override fun onBillingServiceDisconnected() = Unit
        })
    }

    private class BillingSession(
        private val activity: Activity,
        private val onState: (PlusState) -> Unit,
    ) : PlusSession, PurchasesUpdatedListener {

        private val main = Handler(Looper.getMainLooper())
        private val client: BillingClient = BillingClient.newBuilder(activity.applicationContext)
            .setListener(this)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
        private var details: ProductDetails? = null
        @Volatile private var closed = false
        /** Set once the first setup answers OK; [recheck] waits for it. */
        @Volatile private var connected = false
        /** A setup is under way; a second one must not start beside it. */
        @Volatile private var connecting = false
        /** The one retry the screen makes by itself has been used. */
        @Volatile private var retried = false
        private val turns = PlusTurns()

        fun start() {
            emit(PlusState.Loading, turns.next())
            connect()
        }

        private fun connect() {
            connecting = true
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    connecting = false
                    if (result.responseCode == BillingResponseCode.OK) {
                        connected = true
                        refresh()
                    } else {
                        fail(result, turns.next())
                        // A TV just switched on may reach its network a moment later.
                        if (!retried) {
                            retried = true
                            main.postDelayed({ recheck() }, RETRY_MS)
                        }
                    }
                }

                // Once set up, enableAutoServiceReconnection reconnects on the next call.
                override fun onBillingServiceDisconnected() {
                    connecting = false
                }
            })
        }

        /** Play's list of this account's purchases is the truth; the stored token follows it. */
        private fun refresh() {
            val turn = turns.next()
            val params = QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build()
            client.queryPurchasesAsync(params) { result, purchases ->
                if (result.responseCode != BillingResponseCode.OK) {
                    fail(result, turn)
                    return@queryPurchasesAsync
                }
                val plus = purchases.firstOrNull { PRODUCT_ID in it.products }
                if (plus == null) {
                    // Never bought, or refunded since: nothing to send with
                    // requests. A purchase that lands meanwhile has its own,
                    // later turn, so this check cannot undo it.
                    if (turns.isLatest(turn)) storeToken(activity, null)
                    loadPrice(turn)
                } else {
                    apply(plus, turn)
                }
            }
        }

        private fun apply(purchase: Purchase, turn: Int) {
            when (purchase.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    storeToken(activity, purchase.purchaseToken)
                    // Unacknowledged purchases are refunded after three days.
                    if (!purchase.isAcknowledged) {
                        val ack = AcknowledgePurchaseParams.newBuilder()
                            .setPurchaseToken(purchase.purchaseToken).build()
                        client.acknowledgePurchase(ack) { }
                    }
                    emit(PlusState.Owned, turn)
                }
                Purchase.PurchaseState.PENDING -> emit(PlusState.Pending, turn)
                else -> loadPrice(turn)
            }
        }

        private fun loadPrice(turn: Int) {
            val query = QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PRODUCT_ID)
                .setProductType(ProductType.INAPP)
                .build()
            val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(query)).build()
            client.queryProductDetailsAsync(params) { result, found ->
                if (result.responseCode != BillingResponseCode.OK) {
                    fail(result, turn)
                    return@queryProductDetailsAsync
                }
                val product = found.productDetailsList.firstOrNull { it.productId == PRODUCT_ID }
                val price = product?.oneTimePurchaseOfferDetails?.formattedPrice
                details = product
                if (price == null) {
                    emit(PlusState.Unavailable(notSoldHere = true), turn)
                } else {
                    emit(PlusState.ForSale(price), turn)
                }
            }
        }

        override fun recheck() {
            // While a setup is under way it will ask anyway. After one, ask
            // even while disconnected: the call itself is what makes
            // enableAutoServiceReconnection reconnect, so waiting for
            // client.isReady would wait for ever. If none has worked yet there
            // is nothing to reconnect: set it up again.
            when {
                closed || connecting -> Unit
                connected -> refresh()
                else -> connect()
            }
        }

        override fun buy() {
            val product = details ?: return
            val params = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(product).build()))
                .build()
            val result = client.launchBillingFlow(activity, params)
            when (result.responseCode) {
                BillingResponseCode.OK -> Unit
                BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
                else -> fail(result, turns.next())
            }
        }

        override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
            when (result.responseCode) {
                // A purchase result overtakes any check still in flight.
                BillingResponseCode.OK ->
                    purchases?.firstOrNull { PRODUCT_ID in it.products }?.let { apply(it, turns.next()) }
                // Owned on this account already (another TV): read it back.
                BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
                // Backed out of Google Play's sheet: the screen is as it was.
                BillingResponseCode.USER_CANCELED -> Unit
                else -> fail(result, turns.next())
            }
        }

        private fun fail(result: BillingResult, turn: Int) {
            // Google's own text is written for developers: it goes to the log.
            Log.w(TAG, "Google Play answered ${result.responseCode}: ${result.debugMessage}")
            emit(Plus.failed(result.responseCode), turn)
        }

        /**
         * Billing answers on its own threads; the screen hears on the main
         * one, and only the newest answer ([PlusTurns]): a check that a later
         * check or a purchase has overtaken changes nothing.
         */
        private fun emit(state: PlusState, turn: Int) {
            main.post { if (!closed && turns.isLatest(turn)) onState(state) }
        }

        override fun close() {
            closed = true
            main.removeCallbacksAndMessages(null)
            client.endConnection()
        }
    }
}
