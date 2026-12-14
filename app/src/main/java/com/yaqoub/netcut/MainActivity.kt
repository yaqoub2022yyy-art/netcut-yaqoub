package com.yaqoub.netcut

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val networkLabel = currentNetworkLabel(this)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NetCutHome(networkLabel = networkLabel)
                }
            }
        }
    }
}

private fun currentNetworkLabel(context: Context): String {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = manager.activeNetwork ?: return "لا يوجد اتصال نشط"
    val capabilities = manager.getNetworkCapabilities(network)
        ?: return "تعذر قراءة حالة الاتصال"
    return when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "متصل عبر Wi-Fi"
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "متصل عبر بيانات الهاتف"
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "متصل عبر Ethernet"
        else -> "متصل عبر شبكة أخرى"
    }
}

@Composable
private fun NetCutHome(networkLabel: String) {
    val message = remember { mutableStateOf("لم يبدأ فحص الشبكة بعد.") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "NetCut YaQoub",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = "مراقبة الشبكات وإدارتها بصلاحيات مخوّلة",
            style = MaterialTheme.typography.bodyMedium
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text("حالة الاتصال", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(networkLabel)
            }
        }

        Text("الأجهزة المكتشفة", style = MaterialTheme.typography.titleLarge)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text("لا توجد نتائج حتى الآن")
                Spacer(Modifier.height(6.dp))
                Text(
                    "سيُضاف محرك اكتشاف الشبكة في المرحلة التالية. قد لا تتمكن هواتف Android من رؤية جميع الأجهزة بسبب عزل العملاء وإعدادات نقطة الوصول.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Button(
            onClick = { message.value = "محرك الاكتشاف قيد التطوير ولم يُفعّل بعد." },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("فحص الشبكة")
        }

        OutlinedButton(
            onClick = {
                message.value = "إدارة السرعة وقطع الاتصال تتطلب واجهة إدارة مخوّلة من الراوتر."
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("إدارة السرعة والاتصال")
        }

        Text(message.value, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        Text(
            text = "تنبيه: اكتشاف الأجهزة لا يمنح صلاحية قطع اتصالها أو تغيير سرعتها. تعمل أدوات الإدارة فقط على الشبكات التي تملك حق إدارتها، وباستخدام واجهة مدعومة ومصادقة مناسبة.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}
