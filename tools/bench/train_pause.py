"""Offline candidate only. Input: PaddleSpeech Rhy_e2e/baker_alignment_tone.zip."""
import argparse
import hashlib
from pathlib import Path
import re
import zipfile
from sklearn.feature_extraction import DictVectorizer
from sklearn.linear_model import LogisticRegression


def rows(archive):
    for name in sorted(archive.namelist()):
        if not name.endswith('.TextGrid'):
            continue
        words = archive.read(name).decode().split('item [2]')[0]
        syllables, pauses = [], set()
        for token in re.findall('text = "(.*?)"', words):
            if token in {'sp2', 'sp3'}:
                pauses.add(len(syllables))
            elif token and not token.startswith('sp'):
                syllables.append(token.rstrip('012345').replace('ü', 'u').replace('v', 'u'))
        for i in range(5, min(len(syllables)-3, 17)):
            window = syllables[i-3:i+3]
            features = {str(j): v for j, v in enumerate(window)}
            features.update({f'p{j}': a+'_'+b for j,(a,b) in enumerate(zip(window,window[1:]))})
            features['index'] = str(i)
            yield int(Path(name).stem), features, int(i in pauses)


def main(src, dest):
    if hashlib.sha256(src.read_bytes()).hexdigest() != 'db796f321a095f546efd74629a94a27c183d3729cc41570cd547857b4f03b90a':
        raise ValueError('Unexpected alignment archive')
    with zipfile.ZipFile(src) as z:
        train, test = [], []
        for uid, features, y in rows(z):
            (test if uid % 10 == 0 else train).append((features,y))
    vectorizer = DictVectorizer()
    X = vectorizer.fit_transform(f for f,_ in train)
    used = X.getnnz(axis=0) >= 8
    model = LogisticRegression(C=.6, max_iter=300, solver='liblinear').fit(X[:,used], [y for _,y in train])
    weights = dict(zip(vectorizer.get_feature_names_out()[used],model.coef_[0]))
    with dest.open('x') as out:
        print('bias', model.intercept_[0], file=out)
        for k,v in weights.items():
            print(k,round(float(v),7),file=out)
    scores = model.decision_function(vectorizer.transform(f for f,_ in test)[:,used])
    print('train/test boundaries',len(train),len(test),'positive',sum(y for _,y in test),'weights',len(weights))
    for threshold in (0, .85, 1.4, 2.2):
        predictions = [y for score,(_,y) in zip(scores,test) if score>=threshold]
        print('logit',threshold,'predicted',len(predictions),'correct',sum(predictions),'precision',sum(predictions)/max(1,len(predictions)))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('archive', type=Path)
    parser.add_argument('dest', type=Path)
    args=parser.parse_args()
    main(args.archive,args.dest)
