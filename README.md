# Bravia Remote

Sony BRAVIA (IP Control / IRCC) 用の Android リモコンアプリ。

## 機能
- 同一ネットワークのBRAVIAを自動検出 (SSDP + /24サブネットスキャン)
- PIN登録 または 事前共有キー(PSK)登録、複数台登録・切替
- 電源 / 入力切替 / HDMI直接切替 / ミュート / テンキー1〜12 / 音量 / ch / 十字キー / 再生系

## テレビ側の設定
設定 > ネットワークとインターネット > ホームネットワーク > IP制御
- 認証: 「標準とPre-Shared Key」(PINもPSKも使える)
- PSKで登録する場合は事前共有キーを設定
- 待機中の電源ONには「リモートスタート」等(機種により名称が異なる)をON

## ビルド
### GitHub Actions
このフォルダの中身をリポジトリのルートに置いて push すると `.github/workflows/build.yml` が
debug APK をビルドし、Actions の Artifacts (BraviaRemote-debug-apk) に出力します。
`v1.0.0` のようなタグを push すると Release にも APK が付きます。
手動実行は Actions タブの "Run workflow"。

### ローカル
Android Studio で開いて Run。
