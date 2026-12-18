package kr.co.moguchonforpet.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * 푸시: 기존 nachocode 앱과 같은 Firebase 프로젝트를 쓴다.
 * 모든 기기를 토픽 "all"(+ "android")에 구독시켜, Firebase 콘솔에서 토픽으로 보내면 전체 발송이 된다.
 * 알림을 누르면 열 주소는 data 의 "link" 키로 보낸다 (moguchonforpet.co.kr 주소만 허용).
 */
object Push {
    fun start(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                ctx.getString(R.string.notification_channel_id),
                ctx.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            )
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        if (FirebaseApp.getApps(ctx).isEmpty()) return // google-services.json 없이 빌드한 경우
        FirebaseMessaging.getInstance().subscribeToTopic("all")
            .addOnFailureListener { Log.w("Push", "topic subscribe failed", it) }
        FirebaseMessaging.getInstance().subscribeToTopic("android")
    }
}

class PushService : FirebaseMessagingService() {
    /** 앱이 백그라운드일 때 notification 메시지는 시스템이 띄운다. 여기는 앱이 화면에 있을 때와 data 전용 메시지. */
    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: message.data["title"] ?: return
        val body = message.notification?.body ?: message.data["body"].orEmpty()
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("link", message.data["link"])
        val pending = PendingIntent.getActivity(
            this, message.messageId.hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            NotificationManagerCompat.from(this).notify(message.messageId.hashCode(), n)
        } catch (e: SecurityException) {
            // 알림 권한을 거부한 경우
        }
    }

    override fun onNewToken(token: String) {
        // 토픽으로 발송하므로 토큰을 따로 저장할 필요가 없다
    }
}
