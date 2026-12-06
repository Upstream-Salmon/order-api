# order-api

商品の注文と在庫を模した、小さな REST API です。
持ち帰り課題の練習として、API・テーブル・エラーの設計から、実装、テストまでを行いました。

## 使っている技術

- Java 25 / Spring Boot 4.2
- Spring Web MVC / Spring Data JPA / Bean Validation
- PostgreSQL 18
- Docker / Docker Compose
- JUnit 5 / Mockito / MockMvc / Testcontainers

## 動かし方

```bash
cp .env.example .env        # DB 名・ユーザー・パスワードを設定する(.env は Git に入れない)
docker compose up --build   # PostgreSQL とアプリを起動(http://localhost:8080)
docker compose down         # 停止
./mvnw test                 # テスト(Docker Desktop の起動が必要)
```

起動時に `schema.sql` でテーブルを作り直し、`data.sql` で商品を8件登録します(在庫はすべて10)。アプリを起動するたびに初期状態に戻ります。

```bash
# 注文を作成する
curl -i -X POST localhost:8080/orders \
  -H 'Content-Type: application/json' \
  -d '{"productId":1,"quantity":2}'

# 注文を取得する
curl -i localhost:8080/orders/1
```

## API

| メソッド | パス         | 説明                       | 成功                     | エラー                                     |
| -------- | ------------ | -------------------------- | ------------------------ | ------------------------------------------ |
| POST     | /orders      | 注文を作成し、在庫を減らす | 201(Location ヘッダ付き) | 400 入力不正 / 404 商品なし / 409 在庫不足 |
| GET      | /orders/{id} | 注文を取得する             | 200                      | 404 注文なし                               |

### リクエスト(POST /orders)

```json
{ "productId": 1, "quantity": 2 }
```

- `productId`:必須
- `quantity`:必須、1以上

### レスポンス(POST・GET 共通)

```json
{
  "orderId": 1,
  "productId": 1,
  "quantity": 2,
  "totalAmount": 10000,
  "createdAt": "2026-11-30T00:24:07.145"
}
```

### エラーレスポンス

エラーは ProblemDetail(RFC 9457)の形式で返します(`Content-Type: application/problem+json`)。

```json
{ "title": "Not Found", "status": 404, "detail": "商品が見つかりませんでした。" }
```

## テーブル

- `products`:id, name, price, stock(`stock >= 0` の CHECK 制約)
- `orders`:id, product_id(products への外部キー), user_id, quantity(`quantity > 0` の CHECK 制約), unit_price, created_at

`orders.unit_price` には注文時点の単価を保存しています。あとで商品の価格が変わっても、注文の金額が変わらないようにするためです。

## 設計の意図

### 層の分け方

- Controller:HTTP とアプリケーションの橋渡し。リクエストの受け取りと入力チェック(`@Valid`)、ステータスコードとヘッダの組み立てを担当し、Web の事情をここで吸収する
- Service:処理の流れとトランザクションの境界。商品の取得、在庫の減算、注文の保存を1つの手順としてまとめる
- Repository:Entity の保存と取得
- Entity:データと、そのデータ自身が守るべき制約
- DTO:API の入出力の形

処理の流れは Service に、Entity 自身の制約は Entity に置く、という分け方にしています。

### 在庫のルールを Product に持たせた理由

「在庫はマイナスにならない」というルールを `Product.decreaseStock` の中にまとめました。在庫の判定と減算を Product 自身が行うので、呼び出す側がチェックを書き忘れても在庫が壊れません。setter は用意していません。

### トランザクションの範囲と、失敗したときに戻るもの

`OrderService.create` 全体を `@Transactional` で1つのトランザクションにしています。在庫の減算と注文の作成は、どちらか片方だけが成功すると矛盾する(在庫だけ減って注文がない、など)ためです。

- 非検査例外がメソッドの外に出た場合はロールバックされ、在庫の UPDATE と注文の INSERT はどちらも取り消されます
- 在庫不足(409)の場合は、減算の前に判定しているので、DB にはまだ何も変更がありません
- 在庫の UPDATE は、JPA の変更検知(dirty checking)によってコミット直前に発行されます

### Clock を注入した理由

`LocalDateTime.now()` を直接呼ぶと、実行するたびに時刻が変わり、テストで期待値を書けません。`Clock` をコンストラクタで受け取るようにし、本番では現在時刻の Clock を、テストでは `Clock.fixed` で固定した Clock を渡しています。これにより、`createdAt` が正しく設定されることをテストで確認できます。

### エラーレスポンス(ProblemDetail)

RFC 9457 という標準の形式に合わせることで、エラーの形をそろえ、クライアント側が同じ方法で処理できるようにしました。404・409 では `detail` に理由を入れています。

### テストの方針

- 単体テスト(JUnit 5 + Mockito):OrderService を対象に、正常・在庫不足・在庫ちょうど(境界値)・商品なし・注文の取得・注文なしの6ケース。外部とのつなぎ目である Repository はモックにし、Entity は本物を使いました。結果(在庫・合計金額・作成日時)と、保存した/しなかったことを確認しています
- 結合テスト(MockMvc):アプリを起動し、URL の対応・JSON の変換・`@Valid`・ステータスコード・Location ヘッダなど、HTTP を通さないと確かめられないことを確認しました(201 と 400 の2ケース)

## 試したこと/分かったこと

### PostgreSQL と Docker Compose への移行

- DB を H2 から PostgreSQL に移した。H2 はロックのかかり方や実行計画が本番の DB と違うため、同時更新や実行計画を本番と同じ DB で確かめられるようにした
- Docker Compose で、アプリと DB を別々のコンテナとして起動する。アプリは DB にサービス名(`db`)で接続し、パスワードは `.env`(Git に入れない)から環境変数で渡す。アプリの Dockerfile はマルチステージにし、実行用のイメージには JRE と jar だけを入れた
- テストは Testcontainers で、実行のたびに新しい PostgreSQL を立てる。手元で何が起動しているかに左右されず、CI でも同じ結果になるようにするため

## やらなかったこと

- **認証**:範囲外としたため、userId は Service の定数で固定しています
- **同時注文への対策**:在庫を読んでから更新するまでの間に別の注文が入ると、ロストアップデートが起こりえます。今回は範囲を絞るため対応していません
- **400 で項目ごとの詳細を返すこと**:現在は汎用のメッセージのみです
- **自前の例外クラス**:Service が `ResponseStatusException` で HTTP ステータスを直接決めており、Service が HTTP を知っている状態です

## 今後やるなら

1. **同時注文への対策**:同じ商品に注文が集中する在庫には、条件付き UPDATE(`UPDATE ... SET stock = stock - ? WHERE id = ? AND stock >= ?`)か悲観ロックを使う。楽観ロックは競合時に失敗が多くなり、やり直しの処理が必要になるため
2. **自前の例外と `@RestControllerAdvice`**:Service は「商品がない」「在庫が足りない」といった例外を投げ、HTTP ステータスへの変換は Web 層で行う
3. **400 の詳細**:項目名とメッセージを ProblemDetail の追加プロパティで返す
4. **`createdAt` のタイムゾーン**:現在はサーバーの時刻をタイムゾーンなしで保存しているので、扱いを明確にする
