import UIKit

/// 관리자(blog.moguchonforpet.co.kr/admin/app-logo)에서 정한 기간별 아이콘·스플래시.
/// 실행할 때 서버 설정을 받아 저장해 두고, 지금 시각에 맞는 일정을 기기에서 고른다(오프라인에서도 동작).
/// 규칙은 Android AppConfig.kt · server/src/logic.js 와 같다: 기간 안의 일정 중 시작이 가장 늦은 것.
enum AppConfig {
    static let configURL = URL(string: "https://mungsu-app-api.leehyosik.workers.dev/config")!
    private static let key = "app_config"

    struct Choice {
        let icon: String
        let splash: (image: UIImage, bg: UIColor)?
    }

    private static var splashDir: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("splash", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private static func parseDate(_ s: Any?) -> Date? {
        guard let s = s as? String else { return nil }
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f.date(from: s)
    }

    /// 서버가 주는 이미지 주소의 마지막 부분(32자리 해시.확장자)만 파일 이름으로 쓴다
    private static func fileName(_ url: Any?) -> String? {
        guard let s = url as? String, let name = s.split(separator: "/").last.map(String.init) else { return nil }
        return name.range(of: "^[a-f0-9]{32}\\.(png|jpg|webp)$", options: .regularExpression) != nil ? name : nil
    }

    private static func color(_ hex: Any?) -> UIColor {
        guard let s = hex as? String, s.count == 7, let v = UInt32(s.dropFirst(), radix: 16) else { return .white }
        return UIColor(red: CGFloat(v >> 16 & 0xFF) / 255, green: CGFloat(v >> 8 & 0xFF) / 255, blue: CGFloat(v & 0xFF) / 255, alpha: 1)
    }

    static func choose(now: Date = Date()) -> Choice {
        guard let data = UserDefaults.standard.data(forKey: key),
              let cfg = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        else { return Choice(icon: "default", splash: nil) }

        var best: [String: Any]?
        var bestStart = Date.distantPast
        for s in cfg["schedules"] as? [[String: Any]] ?? [] {
            guard let start = parseDate(s["start"]), let end = parseDate(s["end"]) else { continue }
            if start <= now, now < end, start >= bestStart {
                best = s
                bestStart = start
            }
        }
        let splashJSON = (best?["splash"] as? [String: Any]) ?? (cfg["defaultSplash"] as? [String: Any])
        var splash: (image: UIImage, bg: UIColor)?
        if let sj = splashJSON, let name = fileName(sj["url"]),
           let img = UIImage(contentsOfFile: splashDir.appendingPathComponent(name).path) {
            splash = (img, color(sj["bg"]))
        }
        let icon = (best?["icon"] as? String) ?? (cfg["defaultIcon"] as? String) ?? "default"
        return Choice(icon: icon, splash: splash)
    }

    /// 서버 설정을 받아 저장하고, 앞으로 쓸 스플래시 이미지를 미리 내려받는다. 다음 실행부터 반영.
    static func refresh() {
        URLSession.shared.dataTask(with: configURL) { data, response, _ in
            guard let data, (response as? HTTPURLResponse)?.statusCode == 200,
                  let cfg = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
            else { return }
            var urls: [String] = []
            if let s = (cfg["defaultSplash"] as? [String: Any])?["url"] as? String { urls.append(s) }
            for s in cfg["schedules"] as? [[String: Any]] ?? [] {
                if let u = (s["splash"] as? [String: Any])?["url"] as? String { urls.append(u) }
            }
            let dir = splashDir
            var keep = Set<String>()
            for u in urls {
                guard let name = fileName(u), let url = URL(string: u) else { continue }
                keep.insert(name)
                let target = dir.appendingPathComponent(name)
                if FileManager.default.fileExists(atPath: target.path) { continue }
                if let bytes = try? Data(contentsOf: url) { try? bytes.write(to: target, options: .atomic) }
            }
            for f in (try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? [] where !keep.contains(f) {
                try? FileManager.default.removeItem(at: dir.appendingPathComponent(f))
            }
            UserDefaults.standard.set(data, forKey: key)
        }.resume()
    }

    /// 홈 화면 아이콘 전환. iOS 는 바꿀 때마다 "아이콘이 변경되었습니다" 알림을 시스템이 띄운다(막을 수 없음).
    static func applyIcon() {
        let app = UIApplication.shared
        guard app.supportsAlternateIcons, app.applicationState == .active else { return }
        let key = choose().icon
        let alternates = ((Bundle.main.infoDictionary?["CFBundleIcons"] as? [String: Any])?["CFBundleAlternateIcons"] as? [String: Any]) ?? [:]
        // 앱에 들어 있지 않은 아이콘이면 기본으로
        let wanted: String? = key == "default" || alternates["AppIcon-\(key)"] == nil ? nil : "AppIcon-\(key)"
        if app.alternateIconName != wanted { app.setAlternateIconName(wanted) }
    }
}
