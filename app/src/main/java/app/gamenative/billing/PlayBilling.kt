package app.gamenative.billing

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.mutableStateOf

/** GameNative sells memberships here. PukeyDS sells nothing, so this only answers "no" to the code that asks. */
object PlayBilling {
    data class Plan(val tier: String, val price: String)

    sealed class PurchaseOutcome {
        data object Success : PurchaseOutcome()
        data object Cancelled : PurchaseOutcome()
        data class Failed(val message: String) : PurchaseOutcome()
    }

    val hasActivePlan = mutableStateOf(false)
    val cachedPlans = mutableStateOf<List<Plan>>(emptyList())

    fun refresh() = Unit
    fun isPlayInstall(): Boolean = false
    fun enabled(context: Context): Boolean = false
    fun plans(): List<Plan> = emptyList()
    fun purchase(activity: Activity, plan: Plan): PurchaseOutcome = PurchaseOutcome.Failed("Not available")
    fun linkAccount(accountId: String) = Unit
    fun unlinkAccount() = Unit
}
