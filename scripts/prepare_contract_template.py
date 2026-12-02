"""Prepare fillable fields and their layout in the supplied Word contract."""
from pathlib import Path
import re
from zipfile import ZipFile
from xml.etree import ElementTree as ET
from io import BytesIO
from copy import deepcopy

ROOT = Path(__file__).resolve().parents[1]
RESOURCES = ROOT / "G5_BE/src/main/resources/contracts"
SOURCE = RESOURCES / "BK_VTCOMS_Hop_dong_dao_tao_nghe.docx"
DESTINATION = RESOURCES / "training-contract-template.docx"
NS = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
W = "{" + NS["w"] + "}"


def date_parts(key):
    return [key + "Day", key + "Month", key + "Year"]


def paragraph_text(node):
    return "".join(n.text or "" for n in node.findall(".//w:t", NS))


def tokens(node, keys):
    """Replace dot ranges even when Word splits one blank across several text runs."""
    text = paragraph_text(node)
    matches = list(re.finditer(r"\.{2,}", text))
    if len(matches) != len(keys):
        raise ValueError(f"Expected {len(keys)} blanks, found {len(matches)}: {text}")
    for match, key in reversed(list(zip(matches, keys))):
        replacement = "${" + key + "}"
        offset = 0
        inserted = False
        for element in node.findall(".//w:t", NS):
            original = element.text or ""
            end = offset + len(original)
            if end > match.start() and offset < match.end():
                start_cut = max(0, match.start() - offset)
                end_cut = min(len(original), match.end() - offset)
                element.text = original[:start_cut] + (replacement if not inserted else "") + original[end_cut:]
                inserted = True
            offset = end


def full_text(node, value):
    elements = node.findall(".//w:t", NS)
    elements[0].text = value
    for element in elements[1:]:
        element.text = ""


def split_fields(body, index, second_label):
    paragraph = body[index]
    first, second_value = paragraph_text(paragraph).split(" " + second_label, 1)
    full_text(paragraph, first)

    second = ET.Element(W + "p")
    second.append(deepcopy(paragraph.find("w:pPr", NS)))
    run = ET.SubElement(second, W + "r")
    run_properties = paragraph.find("w:r/w:rPr", NS)
    if run_properties is not None:
        run.append(deepcopy(run_properties))
    ET.SubElement(run, W + "t").text = second_label + second_value
    body.insert(index + 1, second)


def prepare():
    with ZipFile(SOURCE) as original:
        raw_xml = original.read("word/document.xml")
        namespaces = dict(value for _, value in ET.iterparse(BytesIO(raw_xml), events=("start-ns",)))
        for prefix, uri in namespaces.items():
            ET.register_namespace(prefix, uri)
        document = ET.fromstring(raw_xml)
        used_uris = set()
        for element in document.iter():
            for name in (element.tag, *element.attrib):
                if name.startswith("{"):
                    used_uris.add(name[1:].split("}", 1)[0])
        # Keep declarations referenced by mc:Ignorable even when no element uses that prefix.
        for prefix, uri in namespaces.items():
            if uri not in used_uris:
                document.set("xmlns:" + prefix if prefix else "xmlns", uri)
        body = document.find("w:body", NS)
        mapping = {
            10: date_parts("agreementDate") + ["agreementPlace"],
            20: ["studentName"], 21: date_parts("studentDateOfBirth"),
            22: ["studentIdentityNumber"], 23: ["studentAddress"],
            24: ["studentPhone", "studentEmail"], 25: ["studentExperience"],
            26: ["emergencyContactName", "emergencyRelationship"], 27: ["emergencyContactPhone"],
            31: ["courseName"], 36: ["durationMonths"],
            37: date_parts("startsOn") + date_parts("endsOn") + date_parts("latestOpeningOn"),
            49: ["initialTotalInWords"],
            141: date_parts("effectiveOn"),
        }
        for index, keys in mapping.items():
            tokens(body[index], keys)
        full_text(body[3], "Thời hạn đào tạo: ${durationMonths} tháng")
        # Receiving details follow the centre's current bank account. Sent PDFs are frozen.
        full_text(body[16], "Tài khoản nhận thanh toán: ${centerBankAccount}")
        full_text(body[17], "Chủ tài khoản: ${centerBankAccountHolder} Ngân hàng: ${centerBankName}")
        rows = body[47].findall("w:tr", NS)
        tokens(rows[1].findall("w:tc", NS)[1], ["tuitionDue"])
        tokens(rows[2].findall("w:tc", NS)[1], ["depositDue"])

        # Preserve existing supplementary terms, without reintroducing a payment-schedule section.
        additional_terms = deepcopy(body[148])
        full_text(additional_terms, "${additionalTerms}")
        body.insert(149, additional_terms)

        for index in (21, 37, 141):
            for element in body[index].findall(".//w:t", NS):
                element.text = (element.text or "").replace(" /${", "/${")

        for index in (*range(12, 18), *range(20, 28)):
            spacing = body[index].find("w:pPr/w:spacing", NS)
            spacing.set(W + "after", "80")
            spacing.set(W + "line", "264")

        # Keep the contact section consistent with the current contract form.
        del body[134:136]

        for index, label in ((26, "Quan hệ:"), (24, "Email:"), (17, "Ngân hàng:"), (15, "Email:")):
            split_fields(body, index, label)

        transformed = ET.tostring(document, xml_declaration=True, encoding="UTF-8")
        with ZipFile(DESTINATION, "w") as output:
            for item in original.infolist():
                output.writestr(item, transformed if item.filename == "word/document.xml" else original.read(item.filename))
    print(f"Prepared {DESTINATION.name} from the original template; all clauses and table styles retained.")


if __name__ == "__main__":
    prepare()
