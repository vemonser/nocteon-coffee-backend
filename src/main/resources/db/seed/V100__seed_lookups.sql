-- Demo data for local development and CI. This location is excluded in production.
-- Depends only on db/migration schema + reference data.

-- =========================================================
-- Categories
-- =========================================================

INSERT INTO categories (slug) VALUES
('coffee'),
('equipment'),
('gift-cards');

INSERT INTO category_translations (category_id, language, name, description) VALUES
(1,'en','Coffee','Specialty coffee beans'),
(1,'ar','القهوة','حبوب قهوة مختصة'),

(2,'en','Equipment','Coffee brewing equipment'),
(2,'ar','معدات التحضير','معدات تحضير القهوة'),

(3,'en','Gift Cards','Gift cards'),
(3,'ar','بطاقات الهدايا','بطاقات الهدايا');

-- =========================================================
-- Origins
-- =========================================================

INSERT INTO origins (slug, code) VALUES
('ethiopia','ET'),
('colombia','CO'),
('brazil','BR'),
('kenya','KE'),
('panama','PA');

INSERT INTO origin_translations (origin_id, language, name, description) VALUES
(1,'en','Ethiopia','Origin'),
(1,'ar','إثيوبيا','منشأ'),

(2,'en','Colombia','Origin'),
(2,'ar','كولومبيا','منشأ'),

(3,'en','Brazil','Origin'),
(3,'ar','البرازيل','منشأ'),

(4,'en','Kenya','Origin'),
(4,'ar','كينيا','منشأ'),

(5,'en','Panama','Origin'),
(5,'ar','بنما','منشأ');

-- =========================================================
-- Farms
-- =========================================================

INSERT INTO farms (origin_id, slug) VALUES
(1,'yirgacheffe'),
(1,'guji'),
(2,'huila'),
(3,'mogiana'),
(4,'nyeri');

INSERT INTO farm_translations
(farm_id, language, name, country, description)
VALUES
(1,'en','Yirgacheffe Farm','Ethiopia','Demo Farm'),
(1,'ar','مزرعة يرقاشيف','إثيوبيا','مزرعة تجريبية'),

(2,'en','Guji Farm','Ethiopia','Demo Farm'),
(2,'ar','مزرعة قوجي','إثيوبيا','مزرعة تجريبية'),

(3,'en','Huila Farm','Colombia','Demo Farm'),
(3,'ar','مزرعة هويلا','كولومبيا','مزرعة تجريبية'),

(4,'en','Mogiana Farm','Brazil','Demo Farm'),
(4,'ar','مزرعة موجيانا','البرازيل','مزرعة تجريبية'),

(5,'en','Nyeri Farm','Kenya','Demo Farm'),
(5,'ar','مزرعة نييري','كينيا','مزرعة تجريبية');

-- =========================================================
-- Roast Levels
-- =========================================================

INSERT INTO roast_levels(slug,color) VALUES
('light','#E8C39E'),
('medium-light','#C78652'),
('medium','#9A5A2D'),
('medium-dark','#63341B'),
('dark','#2B1810');

INSERT INTO roast_level_translations
(roast_level_id,language,name,description)
VALUES
(1,'en','Light',''),
(1,'ar','فاتح',''),

(2,'en','Medium Light',''),
(2,'ar','فاتح متوسط',''),

(3,'en','Medium',''),
(3,'ar','متوسط',''),

(4,'en','Medium Dark',''),
(4,'ar','متوسط غامق',''),

(5,'en','Dark',''),
(5,'ar','غامق','');

-- =========================================================
-- Processing Methods
-- =========================================================

INSERT INTO processing_methods(slug) VALUES
('washed'),
('natural'),
('honey'),
('anaerobic'),
('wet-hulled');

INSERT INTO processing_method_translations
(processing_method_id,language,name,description)
VALUES
(1,'en','Washed',''),
(1,'ar','مغسولة',''),

(2,'en','Natural',''),
(2,'ar','مجففة',''),

(3,'en','Honey',''),
(3,'ar','هاني',''),

(4,'en','Anaerobic',''),
(4,'ar','لاهوائية',''),

(5,'en','Wet Hulled',''),
(5,'ar','تقشير رطب','');

-- =========================================================
-- Coffee Varieties
-- =========================================================

INSERT INTO coffee_varieties(slug) VALUES
('gesha'),
('bourbon'),
('typica'),
('caturra'),
('sl28');

INSERT INTO coffee_variety_translations
(coffee_variety_id,language,name,description)
VALUES
(1,'en','Gesha',''),
(1,'ar','جيشا',''),

(2,'en','Bourbon',''),
(2,'ar','بوربون',''),

(3,'en','Typica',''),
(3,'ar','تيبيكا',''),

(4,'en','Caturra',''),
(4,'ar','كاتورا',''),

(5,'en','SL28',''),
(5,'ar','SL28','');

-- =========================================================
-- Tasting Notes
-- =========================================================

INSERT INTO tasting_notes(slug) VALUES
('chocolate'),
('caramel'),
('berry'),
('citrus'),
('jasmine'),
('honey'),
('nuts'),
('apple');

INSERT INTO tasting_note_translations
(tasting_note_id,language,name)
VALUES
(1,'en','Chocolate'),
(1,'ar','شوكولاتة'),

(2,'en','Caramel'),
(2,'ar','كراميل'),

(3,'en','Berry'),
(3,'ar','توت'),

(4,'en','Citrus'),
(4,'ar','حمضيات'),

(5,'en','Jasmine'),
(5,'ar','ياسمين'),

(6,'en','Honey'),
(6,'ar','عسل'),

(7,'en','Nuts'),
(7,'ar','مكسرات'),

(8,'en','Apple'),
(8,'ar','تفاح');

-- =========================================================
-- Brewing Methods
-- =========================================================

INSERT INTO brewing_methods(slug) VALUES
('v60'),
('espresso'),
('chemex'),
('aeropress'),
('french-press'),
('cold-brew'),
('turkish'),
('moka-pot'),
('filter');

INSERT INTO brewing_method_translations
(brewing_method_id,language,name,description)
VALUES
(1,'en','V60','Use a medium-fine grind and a 1:15 coffee-to-water ratio with water at 92–96°C. Bloom for 30 seconds, then pour in gentle circles; total brew time about 2:30–3:00.'),
(1,'ar','V60','استخدم طحنة متوسطة ناعمة ونسبة 1:15 قهوة إلى ماء بحرارة 92–96°م. بلّل القهوة لمدة 30 ثانية ثم اسكب بحركة دائرية هادئة؛ زمن التحضير حوالي 2:30–3:00.'),

(2,'en','Espresso','Use a fine grind and dose about 18 g for a double shot. Aim for roughly 36 g of espresso in 25–30 seconds at 9 bar.'),
(2,'ar','إسبريسو','استخدم طحنة ناعمة وحوالي 18 جرام للجرعة المزدوجة. استهدف حوالي 36 جرام إسبريسو في 25–30 ثانية عند 9 بار.'),

(3,'en','Chemex','Use a medium-coarse grind and a 1:15 ratio with 92–96°C water. Rinse the filter, bloom for 30–45 seconds, then pour slowly; total brew time about 4–5 minutes.'),
(3,'ar','كيميكس','استخدم طحنة متوسطة خشنة ونسبة 1:15 بماء 92–96°م. اشطف الفلتر وبلّل القهوة 30–45 ثانية ثم اسكب ببطء؛ زمن التحضير حوالي 4–5 دقائق.'),

(4,'en','Aeropress','Use a medium-fine grind and a 1:14 ratio with water at 85–92°C. Steep for 1–2 minutes, then press gently for about 30 seconds.'),
(4,'ar','إيروبرس','استخدم طحنة متوسطة ناعمة ونسبة 1:14 بماء 85–92°م. انقع لمدة 1–2 دقيقة ثم اضغط بلطف لمدة 30 ثانية تقريباً.'),

(5,'en','French Press','Use a coarse grind and a 1:15 ratio with water at 92–96°C. Steep for 4 minutes, then press the plunger slowly.'),
(5,'ar','فرنش برس','استخدم طحنة خشنة ونسبة 1:15 بماء 92–96°م. انقع لمدة 4 دقائق ثم اضغط المكبس ببطء.'),

(6,'en','Cold Brew','Use a coarse grind and a 1:8 coffee-to-water ratio with cold water. Steep in the fridge for 12–18 hours, then strain and dilute to taste.'),
(6,'ar','كولد برو','استخدم طحنة خشنة ونسبة 1:8 قهوة إلى ماء بارد. انقع في الثلاجة 12–18 ساعة ثم صفِّه وخففه حسب الرغبة.');

-- Newer methods are linked by slug rather than hard-coded ids so seed ordering cannot
-- silently attach a guide to the wrong method.
INSERT INTO brewing_method_translations
(brewing_method_id, language, name, description)
SELECT b.id, v.language, v.name, v.description
FROM brewing_methods b
JOIN (VALUES
    ('turkish', 'en', 'Turkish', 'Use a fine grind like powder and a 1:10 ratio with cold water. Heat gently while stirring, remove from heat just before it boils, and let the grounds settle before serving.'),
    ('turkish', 'ar', 'قهوة تركي', 'استخدم طحنة ناعمة جداً مثل البودرة ونسبة 1:10 مع ماء بارد. سخّن بهدوء مع التحريك ثم ارفع عن النار قبل الغليان ودع التفلة تستقر قبل التقديم.'),
    ('moka-pot', 'en', 'Moka Pot', 'Use a fine-medium grind and fill the basket without tamping. Add hot water to the base, heat on low, and remove from the heat as soon as the coffee starts to flow strongly.'),
    ('moka-pot', 'ar', 'موكا بوت', 'استخدم طحنة ناعمة متوسطة واملأ السلة دون ضغط. أضف ماء ساخناً إلى القاعدة وسخّن على نار هادئة ثم ارفع عن النار بمجرد أن يبدأ القهوة بالتدفق بقوة.'),
    ('filter', 'en', 'Filter', 'Use a medium grind and a 1:15–1:16 ratio with water at 92–96°C. Bloom briefly, then brew steadily for about 3–4 minutes.'),
    ('filter', 'ar', 'فلتر', 'استخدم طحنة متوسطة ونسبة 1:15–1:16 بماء 92–96°م. بلّل القهوة قليلاً ثم أكمل التحضير بانتظام لمدة 3–4 دقائق.')
) AS v(slug, language, name, description) ON b.slug = v.slug;

-- =========================================================
-- Pairings
-- =========================================================

INSERT INTO pairings(slug) VALUES
('croissant'),
('cookies'),
('cheesecake'),
('dark-chocolate'),
('dates');

INSERT INTO pairing_translations
(pairing_id,language,name,description)
VALUES
(1,'en','Croissant',''),
(1,'ar','كرواسون',''),

(2,'en','Cookies',''),
(2,'ar','كوكيز',''),

(3,'en','Cheesecake',''),
(3,'ar','تشيز كيك',''),

(4,'en','Dark Chocolate',''),
(4,'ar','شوكولاتة داكنة',''),

(5,'en','Dates',''),
(5,'ar','تمر','');

-- =========================================================
-- Journal Categories
-- =========================================================

INSERT INTO journal_categories(slug) VALUES
('brewing-guides'),
('coffee-origins'),
('coffee-culture');

INSERT INTO journal_category_translations
(journal_category_id,language,name)
VALUES
(1,'en','Brewing Guides'),
(1,'ar','دليل التحضير'),

(2,'en','Coffee Origins'),
(2,'ar','أصول القهوة'),

(3,'en','Coffee Culture'),
(3,'ar','ثقافة القهوة');

-- =========================================================
-- Store policies (draft placeholders, unpublished)
-- =========================================================
-- Approved policy copy must be entered and published from the dashboard.
-- Keeping these drafts unpublished ensures the assistant never serves
-- placeholder wording as a real store policy.

INSERT INTO store_policies (slug, is_published, version) VALUES
('returns', false, 1),
('usage', false, 1),
('shipping', false, 1);

INSERT INTO store_policy_translations (policy_id, language, title, content)
SELECT p.id, v.language, v.title, v.content
FROM store_policies p
JOIN (VALUES
    ('returns', 'en', 'Returns & Refunds', 'Draft policy placeholder — replace with the approved return and refund policy from the dashboard before publishing.'),
    ('returns', 'ar', 'الإرجاع والاسترداد', 'مسودة مؤقتة — استبدلها بسياسة الإرجاع والاسترداد المعتمدة من لوحة التحكم قبل النشر.'),
    ('usage', 'en', 'Usage & Terms', 'Draft policy placeholder — replace with the approved usage terms from the dashboard before publishing.'),
    ('usage', 'ar', 'الاستخدام والشروط', 'مسودة مؤقتة — استبدلها بشروط الاستخدام المعتمدة من لوحة التحكم قبل النشر.'),
    ('shipping', 'en', 'Shipping', 'Draft policy placeholder — replace with the approved shipping policy from the dashboard before publishing.'),
    ('shipping', 'ar', 'الشحن', 'مسودة مؤقتة — استبدلها بسياسة الشحن المعتمدة من لوحة التحكم قبل النشر.')
) AS v(slug, language, title, content) ON p.slug = v.slug;
