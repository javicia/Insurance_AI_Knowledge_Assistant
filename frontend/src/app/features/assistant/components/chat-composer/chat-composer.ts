import { ChangeDetectionStrategy, Component, ElementRef, afterRenderEffect, computed, input, output, signal, viewChild } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';

/**
 * FASE 34 (F33-016). Mirrors ChatRequest.MAX_QUESTION_LENGTH: the backend now answers 400 beyond
 * this, so the composer stops the user there instead of letting the request fail. The remaining
 * count only appears near the limit - a counter on an empty box is noise.
 */
export const MAX_QUESTION_LENGTH = 2000;
const COUNTER_VISIBLE_FROM = MAX_QUESTION_LENGTH - 200;

/**
 * The question input: Enter sends, Shift+Enter inserts a newline,
 * disabled while a request is in flight so a user cannot accidentally fire concurrent requests.
 */
@Component({
  selector: 'app-chat-composer',
  imports: [MatButtonModule, MatIconModule, MatTooltipModule],
  templateUrl: './chat-composer.html',
  styleUrl: './chat-composer.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ChatComposer {
  readonly disabled = input(false);
  readonly send = output<string>();

  protected readonly value = signal('');
  protected readonly canSend = computed(
    () =>
      this.value().trim().length > 0 &&
      this.value().length <= MAX_QUESTION_LENGTH &&
      !this.disabled(),
  );
  protected readonly maxLength = MAX_QUESTION_LENGTH;
  protected readonly remaining = computed(() => MAX_QUESTION_LENGTH - this.value().length);
  protected readonly showsRemaining = computed(() => this.value().length >= COUNTER_VISIBLE_FROM);

  private readonly textarea = viewChild<ElementRef<HTMLTextAreaElement>>('textarea');

  constructor() {
    // FASE 34 (F33-013): the textarea is disabled while a request is in flight, and a disabled
    // element cannot hold focus - so the browser moved focus to BODY and the user had to click
    // back into the box before asking a second question. The focus call in `submit()` cannot help:
    // the disabling happens after it.
    //
    // `afterRenderEffect` and not `effect`: a plain effect runs before the DOM is updated, so
    // `focus()` landed on an element that still carried `disabled` and was silently ignored.
    // Verified against a real browser - the first version read correctly and did nothing.
    afterRenderEffect(() => {
      if (!this.disabled()) {
        this.textarea()?.nativeElement.focus();
      }
    });
  }

  protected onKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      this.submit();
    }
  }

  protected submit(): void {
    if (!this.canSend()) {
      return;
    }
    this.send.emit(this.value());
    this.value.set('');
    this.textarea()?.nativeElement.focus();
  }
}
