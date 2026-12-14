package com.yaqoub.netcut

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.net.wifi.WifiManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private var devices by mutableStateOf<List<NetworkDevice>>(emptyList())
    private var isScanning by mutableStateOf(false)
    private var statusMessage by mutableStateOf("لم يبدأ فحص الشبكة بعد.")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val networkLabel = currentNetworkLabel(this)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NetCutHome(
                        networkLabel = networkLabel,
                        devices = devices,
                        isScanning = isScanning,
                        statusMessage = statusMessage,
                        onScan = ::startNetworkScan
                    )
                }
            }
        }
    }

    private fun startNetworkScan() {
        if (isScanning) return
        isScanning = true
        statusMessage = "جارٍ فحص الشبكة المحلية..."
        Thread {
            try {
                val result = NetworkScanner.scan(this)
                runOnUiThread {
                    devices = result
                    statusMessage = if (result.isEmpty()) {
                        "لم يُعثر على أجهزة مستجيبة. قد تمنع إعدادات الشبكة اكتشاف بعضها."
                    } else {
                        "اكتمل الفحص. عدد الأجهزة المكتشفة: ${result.size}"
                    }
                    isScanning = false
                }
            } catch (error: Exception) {
                runOnUiThread {
                    statusMessage = error.message ?: "تعذر فحص الشبكة."
                    isScanning = false
                }
            }
        }.start()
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

@androidx.compose.runtime.Composable
private fun NetCutHome(
    networkLabel: String,
    devices: List<NetworkDevice>,
    isScanning: Boolean,
    statusMessage: String,
    onScan: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "NetCut YaQoub",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text("اكتشاف الأجهزة على الشبكة المحلية", style = MaterialTheme.typography.bodyMedium)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text("حالة الاتصال", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(networkLabel)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onScan,
                enabled = !isScanning,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (isScanning) "جارٍ الفحص..." else "فحص الشبكة")
            }
            OutlinedButton(
                onClick = { },
                enabled = false,
                modifier = Modifier.weight(1f)
            ) {
                Text("إدارة السرعة")
            }
        }

        if (isScanning) {
            CircularProgressIndicator()
        }
        Text(statusMessage, style = MaterialTheme.typography.bodySmall)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("الأجهزة المكتشفة", style = MaterialTheme.typography.titleLarge)
            Text("${devices.size}", fontWeight = FontWeight.Bold)
        }

        if (devices.isEmpty()) {
            Text(
                "لا توجد نتائج معروضة. اضغط «فحص الشبكة» لبدء الفحص.",
                style = MaterialTheme.typography.bodyMedium
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(devices, key = { it.ipAddress }) { device ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(device.ipAddress, fontWeight = FontWeight.Bold)
                            Text(
                                "MAC: ${device.macAddress ?: "غير متاح"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                if (device.respondedToProbe) "استجاب للفحص" else "موجود في جدول ARP",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        Text(
            "يعمل الفحص على الشبكة المحلية المتصل بها الهاتف. قد لا تظهر كل الأجهزة بسبب عزل العملاء أو جدار الحماية. اكتشاف الجهاز لا يمنح صلاحية تغيير سرعته أو قطع اتصاله.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary
        )
    }
}
