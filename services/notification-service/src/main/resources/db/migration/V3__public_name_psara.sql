-- The marketplace is called Psara (ADR-0027). Only the name changes, also in a template that an admin edited.
UPDATE email_templates
SET subject = replace(subject, 'KhmerCraft', 'Psara'),
    body_html = replace(body_html, 'KhmerCraft', 'Psara'),
    body_text = replace(body_text, 'KhmerCraft', 'Psara'),
    version = version + 1,
    updated_at = now()
WHERE concat(subject, body_html, body_text) LIKE '%KhmerCraft%';
