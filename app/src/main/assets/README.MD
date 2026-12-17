### 1. Parametry wspólne (dla descriptions oraz answers)

| Parametr | Typ | Wartość domyślna | Wyjaśnienie i dopuszczalne wartości |
| :--- | :--- | :--- | :--- |
| id | Int | 1, 2, 3... | Unikalny identyfikator elementu w obrębie lekcji (liczba całkowita, np. 1, 2). |
| text (lub full_name) | String | "" (pusty) | W descriptions: tekst statyczny w ramce (gdy pusty, ramka się nie rysuje). W answers: pełny tekst wyświetlany po odgadnięciu hasła. |
| picture_src | String | "" (brak) | Nazwa pliku graficznego z folderu res/drawable bez rozszerzenia (np. "bio_6_ne_r1_p_neuron_cialo"). |
| picture_alpha | Float | 0.3 | Przezroczystość obrazka od 0.0 (niewidoczny) do 1.0 (pełna widoczność). W answers po odgadnięciu zmienia się na 1.0. |
| label_x (lub label_px_x) | Float | 0.0 | Pozycja pozioma (oś X) lewego górnego rogu etykiety względem canvas_width (np. 0.0 – 819.0). |
| label_y (lub label_px_y) | Float | 0.0 | Pozycja pionowa (oś Y) lewego górnego rogu etykiety względem canvas_height (np. 0.0 – 596.0). |
| label_width (lub label_widht) | Float | 0.0 (auto) | Szerokość ramki względem canvas_width. Wartość 0.0 lub brak parametru dopasowuje szerokość do tekstu. |
| label_border_width | Float | 1.5 | Grubość obramowania etykiety w dp (0.0 wyłącza ramkę; dowolna liczba > 0 rysuje ramkę niezależnie od `label_background_color`). |
| label_border_color | String | #000000 (#001F3F po odgadnięciu w answers) | Kolor obramowania etykiety (ma zastosowanie wyłącznie gdy `label_border_width` > 0): kod HEX ("#RRGGBB", "#AARRGGBB", "0xRRGGBB", "RRGGBB") lub "transparent". |
| label_background_color | String | #FFFFFF | Kolor wypełnienia tła etykiety (nie wpływa na widoczność ramki): kod HEX ("#RRGGBB", "#AARRGGBB", "0xRRGGBB", "RRGGBB") lub "transparent" (brak tła). |
| label_alpha | Float | 0.85 (tło) / 1.0 (ramka) | Przezroczystość etykiety od 0.0 (całkowicie przezroczyste tło; nie ukrywa ramki, gdy `label_border_width` > 0) do 1.0 (pełne krycie). Wartości z zakresu (0.0, 1.0] skalują krycie tła i obramowania. |
| text_size | Float | 13.0 | Rozmiar czcionki tekstu w sp (np. 11.0, 13.0, 16.0). |
| text_color | String | #000000 (lub wg statusu w answers) | Kolor tekstu: kod HEX ("#RRGGBB", "#AARRGGBB", "0xRRGGBB", "RRGGBB"). W `answers` stosowany po pełnym opanowaniu hasła (`status` = 5). |
| text_alignment | String | "center" | Wyrównanie tekstu w etykiecie. Dopuszczalne wartości: "left", "center", "right", "justify". |
| text_underline | Int | 0 | Podkreślenie tekstu. Dopuszczalne wartości: 1 (podkreślony) lub 0 (brak podkreślenia). |
| audio | String | "" (brak) | Tekst odczytywany głosem (TTS) po kliknięciu etykiety (gdy dźwięk nie jest wyciszony). |

### 2. Parametry występujące wyłącznie w answers

| Parametr | Typ | Wartość domyślna | Wyjaśnienie i dopuszczalne wartości |
| :--- | :--- | :--- | :--- |
| empty | String | "???" | Tekst wyświetlany na etykiecie przed użyciem podpowiedzi (poziom 0, np. "..... ......."). |
| hint1 | String | wartość z empty | Tekst wyświetlany po kliknięciu 1. podpowiedzi (poziom 1, np. "cia.."). |
| answer | String | wartość z text | Główna poprawna odpowiedź (używana domyślnie, gdy brak accepted_answers lub gdy text jest pusty). |
| accepted_answers | Tablica String | [answer] | Lista akceptowanych odpowiedzi wpisanych przez gracza (np. ["ciało", "ciało komórki"]). Wielkość liter nie ma znaczenia. |
| status | Int | 0 | Stan opanowania pytania. Dopuszczalne wartości: 0 do 5 (0 – nierozwiązane, 1–3 – w trakcie nauki, 5 – opanowane). |

