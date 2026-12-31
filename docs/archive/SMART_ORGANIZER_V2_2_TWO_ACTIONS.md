# Smart Organizer V2.2 — two preview actions

The proposal review has only two direct bottom actions, in the existing pinned footer: "Bỏ đề xuất / phân tích lại" and "Sắp xếp N tab". The row uses equal-width, equal-height controls, with the existing accent primary action and neutral secondary control. The selection count and disabled state still follow selected tabs.

Discard retains the existing confirmation and returns to Organizer settings, where Phân loại ngay requests consent for another analysis. X/Back retain the pending preview and return to settings; dismiss retains the preview. The redundant Để sau and Cài đặt Organizer buttons are removed. All per-group editor controls, grouping logic, Worker 0.4.6, consent, scheduling and undo remain unchanged.

The source-policy test and viewport geometry checks passed. The opt-in pinned-footer Robolectric fixture now exercises both buttons. Full Android build and UI tests still require Gradle/Android SDK.
