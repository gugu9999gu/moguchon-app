import FirebaseCore
import FirebaseMessaging
import UIKit
import UserNotifications

/// 푸시: 기존 nachocode 앱과 같은 Firebase 프로젝트를 쓴다. 모든 기기를 토픽 "all"(+ "ios")에 구독시킨다.
/// 알림을 누르면 열 주소는 data 의 "link" 키 (moguchonforpet.co.kr 주소만 허용).
@main
final class AppDelegate: UIResponder, UIApplicationDelegate, UNUserNotificationCenterDelegate, MessagingDelegate {
    var window: UIWindow?
    private let web = WebViewController()

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        // GoogleService-Info.plist 없이 빌드하면 푸시 없이 동작한다
        if Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil {
            FirebaseApp.configure()
            Messaging.messaging().delegate = self
        }
        UNUserNotificationCenter.current().delegate = self
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .badge, .sound]) { _, _ in }
        application.registerForRemoteNotifications()

        window = UIWindow(frame: UIScreen.main.bounds)
        window?.rootViewController = web
        window?.makeKeyAndVisible()
        AppConfig.refresh()
        return true
    }

    func applicationDidBecomeActive(_ application: UIApplication) {
        // 앱이 막 활성화된 순간에 바꾸면 실패하는 경우가 있어 잠시 뒤에 바꾼다
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { AppConfig.applyIcon() }
    }

    func messaging(_ messaging: Messaging, didReceiveRegistrationToken fcmToken: String?) {
        guard fcmToken != nil else { return }
        messaging.subscribe(toTopic: "all")
        messaging.subscribe(toTopic: "ios")
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .list, .sound]) // 앱을 보고 있을 때도 알림 표시
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        if let s = response.notification.request.content.userInfo["link"] as? String,
           let url = URL(string: s), url.host?.hasSuffix("moguchonforpet.co.kr") == true {
            web.open(url)
        }
        completionHandler()
    }
}
