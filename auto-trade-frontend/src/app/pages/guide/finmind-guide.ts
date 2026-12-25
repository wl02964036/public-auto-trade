import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { AuthService } from '../../core/auth/auth.service';

/** 如何取得 FinMind Token（訪客也可以看） */
@Component({
  selector: 'app-finmind-guide',
  imports: [RouterLink],
  template: `
    <article class="guide">
      <h2>如何取得 FinMind Token</h2>
      <p class="lead">
        Auto Trade 的市場行情使用
        <a href="https://finmindtrade.com/" target="_blank" rel="noopener">FinMind</a>
        的台股資料。每位會員使用自己的 FinMind token 查詢，資料不經過我們的伺服器。
      </p>

      <ol class="steps">
        <li>
          <h3>註冊 FinMind 帳號（免費）</h3>
          <p>
            到
            <a href="https://finmindtrade.com/" target="_blank" rel="noopener">finmindtrade.com</a>
            註冊會員。
          </p>
        </li>
        <li>
          <h3>完成信箱驗證</h3>
          <p>到註冊信箱收驗證信並點擊連結。未驗證的帳號可能無法使用 API。</p>
        </li>
        <li>
          <h3>複製 API Token</h3>
          <p>登入 FinMind 後，到會員的使用者資訊頁面找到 API Token，整串複製下來。</p>
        </li>
        <li>
          <h3>貼到 Auto Trade</h3>
          <p>
            登入 Auto Trade 後，到「設定 › FinMind Token」貼上並按「儲存並測試」。
            @if (auth.isLoggedIn()) {
              <a routerLink="/settings/finmind">前往設定</a>
            } @else {
              <a routerLink="/login" [queryParams]="{ returnUrl: '/settings/finmind' }">先登入</a>
            }
          </p>
        </li>
      </ol>

      <h3 class="sub">常見問題</h3>
      <dl class="faq">
        <dt>要錢嗎？</dt>
        <dd>
          FinMind 免費會員每小時可查詢 600 次，看盤足夠。股權分散、還原股價等資料需要 FinMind
          付費方案，畫面上會標示。
        </dd>
        <dt>Token 安全嗎？</dt>
        <dd>
          Token 只存在你的瀏覽器，只會送到 FinMind，不會傳到 Auto Trade
          的伺服器。不想留在電腦上的話，不要勾「記住在這台裝置」。
        </dd>
        <dt>為什麼要自己申請？</dt>
        <dd>FinMind 的使用條款不允許把資料轉發給其他人，所以每個人都用自己的帳號查詢。</dd>
      </dl>
    </article>
  `,
  styles: `
    .guide {
      max-width: 680px;
    }
    h2 {
      margin: 0 0 8px;
      font-size: 1.25rem;
    }
    .lead {
      margin: 0 0 24px;
      color: var(--text-muted);
    }
    a {
      color: var(--accent);
    }
    .steps {
      list-style: none;
      counter-reset: step;
      margin: 0;
      padding: 0;
    }
    .steps li {
      counter-increment: step;
      position: relative;
      padding: 0 0 20px 48px;
    }
    .steps li::before {
      content: counter(step);
      position: absolute;
      left: 0;
      top: 0;
      width: 30px;
      height: 30px;
      display: grid;
      place-items: center;
      border-radius: 50%;
      background: var(--accent-soft);
      color: var(--accent);
      font-weight: 700;
    }
    .steps h3 {
      margin: 4px 0 4px;
      font-size: 1rem;
    }
    .steps p {
      margin: 0;
      color: var(--text-muted);
    }
    .sub {
      margin: 12px 0 8px;
      font-size: 1rem;
    }
    .faq dt {
      margin-top: 12px;
      font-weight: 600;
    }
    .faq dd {
      margin: 4px 0 0;
      color: var(--text-muted);
    }
  `,
})
export class FinmindGuide {
  protected readonly auth = inject(AuthService);
}
