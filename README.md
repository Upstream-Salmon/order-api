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
- インデックス:`orders (user_id, created_at)`。ユーザーごとの注文履歴を新しい順に引く検索のため

`orders.unit_price` には注文時点の単価を保存しています。あとで商品の価格が変わっても、注文の金額が変わらないようにするためです。

## 設計の意図

### 層の分け方

- Controller:HTTP とアプリケーションの橋渡し。リクエストの受け取りと入力チェック(`@Valid`)、ステータスコードとヘッダの組み立てを担当し、Web の事情をここで吸収する
- Service:処理の流れとトランザクションの境界。商品の取得、在庫の減算、注文の保存を1つの手順としてまとめる
- Repository:Entity の保存と取得
- Entity:データと、そのデータ自身が守るべき制約
- DTO:API の入出力の形

処理の流れは Service に、Entity 自身の制約は Entity に置く、という分け方にしています。

### 在庫の判定を SQL に移した理由

在庫の判定と減算を、1つの条件付き UPDATE(`UPDATE Product p SET p.stock = p.stock - :quantity WHERE p.id = :id AND p.stock >= :quantity`)で行っています。以前は `Product.decreaseStock` で判定と減算をしていましたが、読んだ値をもとに計算した結果で上書きするため、同時に注文が来ると更新が消えていました(ロストアップデート)。

- **条件付き UPDATE にした理由**:同じ商品に注文が同時に来ても、後の UPDATE は先の UPDATE のコミットを待ち、更新後の在庫で WHERE を評価し直します。待たされるだけで、失敗するのは在庫が本当に足りないときだけです
- **楽観ロックにしなかった理由**:同じ商品に注文が集中しうると想定しました。楽観ロックでは在庫が残っていても負けた注文が失敗し、リトライが必要になります
- **悲観ロックにしなかった理由**:在庫の判定と減算は SQL 1文で書けるので、Java で判定するために先に `SELECT ... FOR UPDATE` でロックを取る必要がありません。ロックを持つ時間も短くなります
- **デメリット**:在庫のルールが Entity ではなく SQL にあります。また、この UPDATE は DB を直接書き換えるので、`findById` で読んだ `Product` の在庫は古いままになります。そのため、読んだ `Product` の在庫は変更しないようにしています
- 数量が1以上であることは、リクエストの `@Min(1)` で確かめています

### トランザクションの範囲と、失敗したときに戻るもの

`OrderService.create` 全体を `@Transactional` で1つのトランザクションにしています。在庫の減算と注文の作成は、どちらか片方だけが成功すると矛盾する(在庫だけ減って注文がない、など)ためです。

- 非検査例外がメソッドの外に出た場合はロールバックされ、在庫の UPDATE と注文の INSERT はどちらも取り消されます
- 在庫の UPDATE は、`ProductRepository.decreaseStock` を呼んだその場で実行されます(JPA の変更検知は使っていません)
- 更新件数が0件(在庫不足)の場合は 409 を投げ、トランザクションはロールバックされます。注文の INSERT はまだ行っていないので、DB には何も残りません

### Clock を注入した理由

`LocalDateTime.now()` を直接呼ぶと、実行するたびに時刻が変わり、テストで期待値を書けません。`Clock` をコンストラクタで受け取るようにし、本番では現在時刻の Clock を、テストでは `Clock.fixed` で固定した Clock を渡しています。これにより、`createdAt` が正しく設定されることをテストで確認できます。

### エラーレスポンス(ProblemDetail)

RFC 9457 という標準の形式に合わせることで、エラーの形をそろえ、クライアント側が同じ方法で処理できるようにしました。404・409 では `detail` に理由を入れています。

### テストの方針

- 単体テスト(JUnit 5 + Mockito):OrderService を対象に、正常・在庫不足・在庫ちょうど(境界値)・商品なし・注文の取得・注文なしの6ケース。外部とのつなぎ目である Repository はモックにし、Entity は本物を使いました。結果(合計金額・作成日時)と、在庫を減らす UPDATE を正しい引数で呼んだこと、注文を保存した/しなかったことを確認しています。在庫が実際に減るかは、下の同時注文の結合テストで確かめています
- 結合テスト(MockMvc):アプリを起動し、URL の対応・JSON の変換・`@Valid`・ステータスコード・Location ヘッダなど、HTTP を通さないと確かめられないことを確認しました(201 と 400 の2ケース)
- 同時注文の結合テスト(Testcontainers の PostgreSQL):在庫10の商品に数量1の注文を20件同時に投げ、在庫・注文件数・成功件数・409の件数を確かめます。モックではトランザクションや行ロックが再現できないため、本物の DB を使っています

## 試したこと/分かったこと

### PostgreSQL と Docker Compose への移行

- DB を H2 から PostgreSQL に移した。H2 はロックのかかり方や実行計画が本番の DB と違うため、同時更新や実行計画を本番と同じ DB で確かめられるようにした
- Docker Compose で、アプリと DB を別々のコンテナとして起動する。アプリは DB にサービス名(`db`)で接続し、パスワードは `.env`(Git に入れない)から環境変数で渡す。アプリの Dockerfile はマルチステージにし、実行用のイメージには JRE と jar だけを入れた
- テストは Testcontainers で、実行のたびに新しい PostgreSQL を立てる。手元で何が起動しているかに左右されず、CI でも同じ結果になるようにするため

### 在庫の同時更新

- 在庫10の商品に数量1の注文を20件同時に投げるテストを書いた。対策前は20件すべてが成功し、在庫は6〜8残っていた(減算の大半がロストアップデートで消え、在庫10の商品を20個売った)
- 条件付き UPDATE に変えたあとは、成功10件・409が10件・在庫0になり、3回続けて同じ結果になった
- ある程度注文が集中する商品を想定し、エラーが在庫不足のときだけで、ロックを持つ時間も短い条件付き UPDATE を選んだ

### 実行計画とインデックス

- 「特定ユーザーの注文を新しい順に20件」(`WHERE user_id = ? ORDER BY created_at DESC LIMIT 20`)を、100万行(10万ユーザー × 10件)で `EXPLAIN (ANALYZE, BUFFERS)` した。インデックスなしでは表を全件読んで並べ替え、9346ページ(約73MB)・約30ms かかった
- `(user_id, created_at)` の複合インデックスを張ると、14ページ・約0.7ms になった。プランナは Bitmap Index Scan を選んで Sort が残った。Bitmap を止めると Index Scan Backward で Sort がなくなり、約0.2ms になった。昇順のインデックスでも、後ろから読めば DESC に使える
- 同じインデックスがあっても、200行(2ページ)の表では Seq Scan が選ばれた。プランナは統計情報からコストを見積もって安い計画を選ぶので、インデックスは必ず使われるわけではない

### CI(GitHub Actions)

- main への push と、main 向けの PR のたびに、`ubuntu-latest` で `./mvnw -B test` を回す。PR ではマージ後の状態(main + ブランチ)を、マージ後は main そのものを確かめる。ランナーには Docker が入っているので、テストは手元と同じく Testcontainers の PostgreSQL で動く(11件、約30秒)
- テストを1か所わざと壊した PR では、そのテストだけが失敗(`Tests run: 11, Failures: 1`)し、CI が赤くなった。ただし必須チェックにしていないため、赤でもマージボタンは押せた。CI は結果を見せるだけで、マージを止めるにはブランチ保護での設定が必要
- Docker イメージのビルドは CI で回していない。Dockerfile の誤りやイメージが起動しないことは見逃すが、今はイメージからデプロイしておらず、Dockerfile を変えたときは手元の `docker compose up` で確かめているため

## やらなかったこと

- **認証**:範囲外としたため、userId は Service の定数で固定しています
- **400 で項目ごとの詳細を返すこと**:現在は汎用のメッセージのみです
- **自前の例外クラス**:Service が `ResponseStatusException` で HTTP ステータスを直接決めており、Service が HTTP を知っている状態です

## 今後やるなら

1. **自前の例外と `@RestControllerAdvice`**:Service は「商品がない」「在庫が足りない」といった例外を投げ、HTTP ステータスへの変換は Web 層で行う
2. **400 の詳細**:項目名とメッセージを ProblemDetail の追加プロパティで返す
3. **`createdAt` のタイムゾーン**:現在はサーバーの時刻をタイムゾーンなしで保存しているので、扱いを明確にする
