import { Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { map } from 'rxjs';

/** 尚未實作的頁面先用這個佔位，route data 裡的 title 會顯示在畫面上 */
@Component({
  selector: 'app-coming-soon',
  template: `
    <section class="placeholder">
      <h2>{{ title() }}</h2>
      <p>這個頁面還在開發中。</p>
      @if (planned().length) {
        <h3>預計功能</h3>
        <ul>
          @for (item of planned(); track item) {
            <li>{{ item }}</li>
          }
        </ul>
      }
    </section>
  `,
  styles: `
    .placeholder {
      padding: 32px 24px;
      border: 1px dashed var(--line);
      border-radius: var(--radius-lg);
      color: var(--text-muted);
    }
    h2 {
      margin: 0 0 6px;
      font-size: 1.125rem;
      font-weight: 600;
      color: var(--text);
    }
    p {
      margin: 0;
    }
    h3 {
      margin: 20px 0 8px;
      font-size: 0.875rem;
      font-weight: 600;
      color: var(--text);
    }
    ul {
      margin: 0;
      padding-left: 1.25em;
      line-height: 1.9;
    }
  `,
})
export class ComingSoon {
  private readonly route = inject(ActivatedRoute);
  protected readonly title = toSignal(
    this.route.data.pipe(map((d) => (d['title'] as string) ?? '')),
    {
      initialValue: '',
    },
  );
  protected readonly planned = toSignal(
    this.route.data.pipe(map((d) => (d['planned'] as string[]) ?? [])),
    {
      initialValue: [] as string[],
    },
  );
}
